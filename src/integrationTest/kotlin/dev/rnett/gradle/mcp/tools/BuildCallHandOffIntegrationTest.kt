package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.DI
import dev.rnett.gradle.mcp.fixtures.gradle.GradleProjectFixture
import dev.rnett.gradle.mcp.fixtures.gradle.testGradleProject
import dev.rnett.gradle.mcp.fixtures.gradle.withTestGradleDefaults
import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import dev.rnett.gradle.mcp.fixtures.mcp.McpServerFixture
import dev.rnett.gradle.mcp.gradle.BuildId
import dev.rnett.gradle.mcp.gradle.DefaultGradleProvider
import dev.rnett.gradle.mcp.gradle.GradleProvider
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import dev.rnett.gradle.mcp.gradle.build.FinishedBuild
import dev.rnett.gradle.mcp.gradle.build.RunningBuild
import dev.rnett.gradle.mcp.mcp.clientCallBound
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.Dispatchers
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
import kotlin.io.path.createFile
import kotlin.io.path.deleteIfExists
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** A client with a call limit, here Codex with its bound shortened, gets long builds handed to the background. */
class BuildCallHandOffIntegrationTest : BaseMcpServerTest() {

    private lateinit var project: GradleProjectFixture
    private val releaseFile: Path get() = project.path().resolve("build").resolve("release-long-task.txt")

    override fun Scope.createProvider(): GradleProvider {
        return DefaultGradleProvider(
            buildManager = get()
        ).withTestGradleDefaults(
            additionalSystemProps = mapOf("org.gradle.configuration-cache" to "false")
        )
    }

    override fun createFixture(): McpServerFixture = McpServerFixture(
        koinModules = listOf(DI.createModule(createTestConfig())) + createTestModules(),
        clientName = "codex-mcp-client",
        // Codex's 270 seconds shortened to 3; another name would get a different bound, so `BOUND` shows the name was read.
        callBound = { name -> clientCallBound(name, sharedServer = false)?.div(90) }
    )

    @BeforeEach
    override fun setup() = runTest {
        project = testGradleProject {
            buildScript(
                """
                tasks.register("longTask") {
                    val releaseFile = file("build/release-long-task.txt")
                    doLast {
                        // Runs until the test releases it, so the build outlasts the bound however fast the machine is.
                        val deadline = System.currentTimeMillis() + 300_000
                        while (!releaseFile.exists() && System.currentTimeMillis() < deadline) Thread.sleep(100)
                        println("long task released")
                    }
                }
                """.trimIndent()
            )
        }
        releaseFile.deleteIfExists()
        super.setup()
    }

    @AfterEach
    override fun cleanup() = runTest {
        buildManager.listRunningBuilds().forEach { it.stop() }
        super.cleanup()
        project.close()
    }

    @Test
    fun `a foreground build still running at the bound is handed to the background`() = runTest(timeout = 3.minutes) {
        val result = callGradle()
        val text = result.text
        val buildId = buildIdOf(text)

        assertFalse(result.isError == true, text)
        assertTrue("`${ToolNames.WAIT_BUILD}(buildId=\"$buildId\")`" in text, text)
        assertTrue("`${ToolNames.QUERY_BUILD}(buildId=\"$buildId\")`" in text, text)
        val build = assertIs<RunningBuild>(buildManager.getBuild(buildId))

        release()
        val finished = waitUntilFinished(buildId)
        assertTrue("Build finished with outcome: Success" in finished, finished)
        assertEquals(BuildOutcome.Success, (buildManager.getBuild(buildId) as FinishedBuild).outcome)
        assertFalse(build.isRunning)
    }

    @Test
    fun `a task-output call hands over the same way and names the task's output`() = runTest(timeout = 3.minutes) {
        val result = callGradle(captureTaskOutput = ":longTask")
        val text = result.text
        val buildId = buildIdOf(text)

        assertTrue("`${ToolNames.WAIT_BUILD}(buildId=\"$buildId\")`" in text, text)
        assertTrue("`${ToolNames.QUERY_BUILD}(buildId=\"$buildId\", kind=\"TASKS\", query=\":longTask\")`" in text, text)
        assertIs<RunningBuild>(buildManager.getBuild(buildId))

        release()
        waitUntilFinished(buildId)
    }

    @Test
    fun `wait_build waits no longer than the bound`() = runTest(timeout = 3.minutes) {
        val started = server.client.callTool(
            ToolNames.GRADLE,
            buildJsonObject {
                put("projectRoot", project.path().absolutePathString())
                put("commandLine", buildJsonArray { add("longTask") })
                put("background", true)
            }
        )
        val buildId = BuildId(started.text)

        val waited = withRealTime(1.minutes) {
            server.client.callTool(ToolNames.WAIT_BUILD, buildJsonObject {
                put("buildId", buildId.toString())
                put("timeout", 600.0)
            })
        }

        assertTrue(waited.text.startsWith("Wait timed out after $BOUND."), waited.text)
        assertIs<RunningBuild>(buildManager.getBuild(buildId))
    }

    private suspend fun callGradle(captureTaskOutput: String? = null): CallToolResult = withRealTime(2.minutes) {
        server.client.callTool(
            ToolNames.GRADLE,
            buildJsonObject {
                put("projectRoot", project.path().absolutePathString())
                put("commandLine", buildJsonArray { add("longTask") })
                captureTaskOutput?.let { put("captureTaskOutput", it) }
            }
        )
    }

    private fun release() {
        releaseFile.parent.toFile().mkdirs()
        releaseFile.createFile()
    }

    /** Calls `wait_build` again each time the bound ends one, as an agent would, until the build finishes. */
    private suspend fun waitUntilFinished(buildId: BuildId): String = withRealTime(2.minutes) {
        var text: String
        do {
            text = server.client.callTool(ToolNames.WAIT_BUILD, buildJsonObject { put("buildId", buildId.toString()) }).text
        } while (text.startsWith("Wait timed out"))
        text
    }

    private fun buildIdOf(text: String): BuildId = BuildId(text.lineSequence().first().removePrefix("Gradle MCP Build ID: "))

    private val CallToolResult.text: String get() = (content.single() as TextContent).text!!

    private suspend fun <T> withRealTime(timeout: Duration, block: suspend () -> T): T =
        withContext(Dispatchers.Default) { withTimeout(timeout) { block() } }

    private companion object {
        val BOUND = 3.seconds
    }
}
