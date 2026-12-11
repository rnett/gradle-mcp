package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.fixtures.gradle.GradleProjectFixture
import dev.rnett.gradle.mcp.fixtures.gradle.testGradleProject
import dev.rnett.gradle.mcp.fixtures.gradle.withTestGradleDefaults
import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import dev.rnett.gradle.mcp.gradle.BuildId
import dev.rnett.gradle.mcp.gradle.DefaultGradleProvider
import dev.rnett.gradle.mcp.gradle.GradleProvider
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import dev.rnett.gradle.mcp.gradle.build.FinishedBuild
import dev.rnett.gradle.mcp.gradle.build.RunningBuild
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.Method
import io.modelcontextprotocol.kotlin.sdk.types.ProgressNotification
import io.modelcontextprotocol.kotlin.sdk.types.RequestMeta
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.koin.core.scope.Scope
import java.nio.file.Path
import kotlin.io.path.absolutePathString
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class BuildCallCancellationIntegrationTest : BaseMcpServerTest() {

    private lateinit var project: GradleProjectFixture
    private val startedFile: Path get() = project.path().resolve("build").resolve("long-task-started.txt")

    override fun Scope.createProvider(): GradleProvider {
        return DefaultGradleProvider(
            buildManager = get()
        ).withTestGradleDefaults(
            additionalSystemProps = mapOf("org.gradle.configuration-cache" to "false")
        )
    }

    @BeforeEach
    override fun setup() = runTest {
        project = testGradleProject {
            buildScript(
                """
                tasks.register("longTask") {
                    val startedFile = file("build/long-task-started.txt")
                    doLast {
                        startedFile.parentFile.mkdirs()
                        startedFile.writeText("started")
                        Thread.sleep($TASK_SLEEP_MILLIS)
                    }
                }
                """.trimIndent()
            )
        }
        startedFile.deleteIfExists()
        super.setup()
    }

    @AfterEach
    override fun cleanup() = runTest {
        super.cleanup()
        project.close()
    }

    @Test
    fun `cancelling a foreground gradle call stops its build`() = runTest(timeout = 3.minutes) {
        val call = launch {
            server.client.callTool(
                ToolNames.GRADLE,
                buildJsonObject {
                    put("projectRoot", project.path().absolutePathString())
                    put("commandLine", buildJsonArray { add("longTask") })
                }
            )
        }
        awaitRealTime(1.minutes) { while (!startedFile.exists()) delay(100) }
        val build = buildManager.listRunningBuilds().single()

        call.cancelAndJoin()

        // The task sleeps for five minutes, so finishing within one shows the cancel stopped it.
        val finished = awaitRealTime(1.minutes) { build.awaitFinished() }
        assertEquals(BuildOutcome.Canceled, finished.outcome)
        assertIs<FinishedBuild>(buildManager.getBuild(build.id))
    }

    @Test
    fun `cancelling a wait_build call leaves the background build running`() = runTest(timeout = 3.minutes) {
        val started = server.client.callTool(
            ToolNames.GRADLE,
            buildJsonObject {
                put("projectRoot", project.path().absolutePathString())
                put("commandLine", buildJsonArray { add("longTask") })
                put("background", true)
            }
        )
        val buildId = BuildId((started.content.single() as TextContent).text!!)
        awaitRealTime(1.minutes) { while (!startedFile.exists()) delay(100) }
        val build = assertIs<RunningBuild>(buildManager.getBuild(buildId))

        val waiting = CompletableDeferred<Unit>()
        server.client.setNotificationHandler<ProgressNotification>(Method.Defined.NotificationsProgress) {
            waiting.complete(Unit)
            CompletableDeferred(Unit)
        }
        val call = launch {
            server.client.callTool(
                CallToolRequest(
                    CallToolRequestParams(
                        name = ToolNames.WAIT_BUILD,
                        arguments = buildJsonObject {
                            put("buildId", buildId.toString())
                            put("timeout", 600.0)
                        },
                        meta = RequestMeta(buildJsonObject { put("progressToken", "wait-token") })
                    )
                )
            )
        }
        // A progress notification shows the handler is waiting on the build.
        awaitRealTime(1.minutes) { waiting.await() }

        call.cancelAndJoin()
        awaitRealTime(1.minutes) { delay(3.seconds) }

        assertTrue(build.isRunning, "The background build should still be running after its wait_build call was cancelled")
        build.stop()
        awaitRealTime(1.minutes) { build.awaitFinished() }
    }

    private suspend fun <T> awaitRealTime(timeout: Duration, block: suspend () -> T): T =
        withContext(Dispatchers.Default) { withTimeout(timeout) { block() } }

    private companion object {
        const val TASK_SLEEP_MILLIS = 300_000
    }
}
