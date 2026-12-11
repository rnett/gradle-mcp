package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.DI
import dev.rnett.gradle.mcp.TestFixturesBuildConfig
import dev.rnett.gradle.mcp.dependencies.DefaultGradleDependencyService
import dev.rnett.gradle.mcp.dependencies.GradleDependencyService
import dev.rnett.gradle.mcp.fixtures.gradle.GradleProjectFixture
import dev.rnett.gradle.mcp.fixtures.gradle.testGradleProject
import dev.rnett.gradle.mcp.fixtures.gradle.withTestGradleDefaults
import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import dev.rnett.gradle.mcp.fixtures.mcp.McpServerFixture
import dev.rnett.gradle.mcp.gradle.BuildId
import dev.rnett.gradle.mcp.gradle.DefaultGradleProvider
import dev.rnett.gradle.mcp.gradle.GradleProvider
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import dev.rnett.gradle.mcp.gradle.build.RunningBuild
import dev.rnett.gradle.mcp.mcp.clientCallBound
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.koin.core.module.Module
import org.koin.core.scope.Scope
import org.koin.dsl.module
import java.nio.file.Path
import kotlin.io.path.createFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * In a client with a call limit, here Codex with its bound shortened, a dependency report or a REPL `start` still running at the bound
 * returns its run's Build ID, and the same call made once the run has finished answers.
 */
class ReportAndStartHandOffIntegrationTest : BaseMcpServerTest() {

    private lateinit var project: GradleProjectFixture
    private val holdFile: Path get() = project.path().resolve("hold.txt")
    private val heldFile: Path get() = project.path().resolve("build").resolve("held.txt")

    /** Codex's 270 seconds are shortened to 15, long enough for a repeat Gradle's caches make quick; `opencode` has no limit. */
    private var clientName: String = "codex-mcp-client"

    override fun Scope.createProvider(): GradleProvider {
        return DefaultGradleProvider(
            buildManager = get()
        ).withTestGradleDefaults(
            additionalSystemProps = mapOf("org.gradle.configuration-cache" to "false")
        )
    }

    override fun createTestModules(): List<Module> = super.createTestModules() + module {
        single<GradleDependencyService> { DefaultGradleDependencyService(get()) }
    }

    override fun createFixture(): McpServerFixture = McpServerFixture(
        koinModules = listOf(DI.createModule(createTestConfig())) + createTestModules(),
        callBound = { clientCallBound(clientName, sharedServer = false)?.div(18) }
    )

    @BeforeEach
    override fun setup() = runTest {
        project = testGradleProject {
            buildScript(
                """
                plugins { java }
                repositories { mavenCentral() }
                dependencies { testImplementation("org.junit.jupiter:junit-jupiter:${TestFixturesBuildConfig.JUNIT_JUPITER_VERSION}") }

                // Every build of the project waits in configuration while the test holds it, so it outlasts the bound however fast the machine is.
                val holdFile = file("hold.txt")
                if (holdFile.exists()) {
                    file("build").mkdirs()
                    file("build/held.txt").writeText("held")
                    val deadline = System.currentTimeMillis() + 300_000
                    while (holdFile.exists() && System.currentTimeMillis() < deadline) Thread.sleep(100)
                }
                """.trimIndent()
            )
            file(
                "src/main/java/com/example/Hello.java",
                """
                package com.example;
                public class Hello {
                    public static String greet(String name) { return "Hello, " + name + "!"; }
                }
                """.trimIndent()
            )
        }
        super.setup()
    }

    @AfterEach
    override fun cleanup() = runTest {
        holdFile.deleteIfExists()
        buildManager.listRunningBuilds().forEach { it.stop() }
        super.cleanup()
        project.close()
    }

    @Test
    fun `a dependency report still running at the bound returns its Build ID and the same question then answers`() = runTest(timeout = 5.minutes) {
        holdBuilds()
        val handedOff = inspectDependencies()
        val buildId = buildIdOf(handedOff.text)

        assertFalse(handedOff.isError == true, handedOff.text)
        assertTrue("`${ToolNames.WAIT_BUILD}(buildId=\"$buildId\")`" in handedOff.text, handedOff.text)
        assertTrue("narrow the question" in handedOff.text, handedOff.text)
        assertIs<RunningBuild>(buildManager.getBuild(buildId))

        releaseBuilds()
        waitUntilFinished(buildId)

        val answered = inspectDependencies()
        assertFalse(answered.isError == true, answered.text)
        assertTrue("org.junit.jupiter:junit-jupiter" in answered.text, answered.text)
    }

    @Test
    fun `a REPL start still running at the bound returns its Build ID and no session, and start then starts one`() = runTest(timeout = 5.minutes) {
        holdBuilds()
        val handedOff = startRepl()
        val buildId = buildIdOf(handedOff.text)

        assertFalse(handedOff.isError == true, handedOff.text)
        assertTrue("`${ToolNames.WAIT_BUILD}(buildId=\"$buildId\")`" in handedOff.text, handedOff.text)
        assertFalse("REPL session" in handedOff.text, handedOff.text)
        assertIs<RunningBuild>(buildManager.getBuild(buildId))

        releaseBuilds()
        waitUntilFinished(buildId)

        val sessionId = sessionIdOf(startRepl())
        val greeting = runSnippet(sessionId, "com.example.Hello.greet(\"agent\")")
        assertTrue("Hello, agent!" in greeting, greeting)
    }

    @Test
    fun `a restart that is handed off leaves the old session answering`() = runTest(timeout = 5.minutes) {
        val sessionId = startSession()

        holdBuilds()
        val handedOff = startRepl(sessionId)
        val buildId = buildIdOf(handedOff.text)
        assertTrue("`sessionId=\"$sessionId\"`" in handedOff.text, handedOff.text)

        val greeting = runSnippet(sessionId, "com.example.Hello.greet(\"old session\")")
        assertTrue("Hello, old session!" in greeting, greeting)

        releaseBuilds()
        waitUntilFinished(buildId)
    }

    @Test
    fun `cancelling a start during its Gradle run stops the run`() = runTest(timeout = 5.minutes) {
        holdBuilds()
        withRealTime(2.minutes) {
            val call = async { startRepl() }
            while (!heldFile.exists()) delay(100)
            val build = buildManager.listRunningBuilds().single()

            call.cancelAndJoin()

            // The build is still held, so finishing shows the cancel stopped it.
            assertEquals(BuildOutcome.Canceled, build.awaitFinished().outcome)
        }
    }

    @Test
    fun `without a client limit, a report and a start wait for their run`() = runTest(timeout = 5.minutes) {
        clientName = "opencode"

        holdBuilds()
        val report = withRealTime(2.minutes) {
            val call = async { inspectDependencies() }
            while (!heldFile.exists()) delay(100)
            releaseBuilds()
            call.await()
        }
        assertTrue("org.junit.jupiter:junit-jupiter" in report.text, report.text)

        holdBuilds()
        val start = withRealTime(3.minutes) {
            val call = async { startRepl() }
            while (!heldFile.exists()) delay(100)
            releaseBuilds()
            call.await()
        }
        sessionIdOf(start)
    }

    private fun holdBuilds() {
        heldFile.deleteIfExists()
        holdFile.createFile()
    }

    private fun releaseBuilds() {
        holdFile.deleteIfExists()
    }

    private suspend fun inspectDependencies(): CallToolResult = withRealTime(2.minutes) {
        server.client.callTool(ToolNames.INSPECT_DEPENDENCIES, mapOf("projectRoot" to project.pathString())) as CallToolResult
    }

    private suspend fun startRepl(sessionId: String? = null): CallToolResult = withRealTime(3.minutes) {
        server.client.callTool(
            ToolNames.REPL,
            buildMap {
                put("command", "start")
                sessionId?.let { put("sessionId", it) }
                put("projectRoot", project.pathString())
                put("projectPath", ":")
                put("sourceSet", "main")
            }
        ) as CallToolResult
    }

    /** Starts a session as an agent would, waiting out and repeating a start that is handed off, as a cold one can be. */
    private suspend fun startSession(): String {
        while (true) {
            val result = startRepl()
            if (!result.text.startsWith("Gradle MCP Build ID: ")) return sessionIdOf(result)
            waitUntilFinished(buildIdOf(result.text))
        }
    }

    private suspend fun runSnippet(sessionId: String, code: String): String = withRealTime(2.minutes) {
        val result = server.client.callTool(ToolNames.REPL, mapOf("command" to "run", "sessionId" to sessionId, "code" to code)) as CallToolResult
        assertFalse(result.isError == true, result.text)
        result.text
    }

    private fun sessionIdOf(result: CallToolResult): String {
        assertTrue(result.text.startsWith("REPL session started with ID: "), "Expected a session to start, but got: ${result.text}")
        return result.text.lineSequence().first().substringAfter("ID: ")
    }

    /** Calls `wait_build` again each time the bound ends one, as an agent would, until the build finishes. */
    private suspend fun waitUntilFinished(buildId: BuildId): String = withRealTime(3.minutes) {
        var text: String
        do {
            text = server.client.callTool(ToolNames.WAIT_BUILD, mapOf("buildId" to buildId.toString())).text
        } while (text.startsWith("Wait timed out"))
        text
    }

    private fun buildIdOf(text: String): BuildId {
        assertTrue(text.startsWith("Gradle MCP Build ID: "), "Expected the call to be handed off, but got: $text")
        return BuildId(text.lineSequence().first().removePrefix("Gradle MCP Build ID: "))
    }

    private val CallToolResult.text: String get() = content.filterIsInstance<TextContent>().joinToString("\n") { it.text!! }

    private suspend fun <T> withRealTime(timeout: Duration, block: suspend CoroutineScope.() -> T): T =
        withContext(Dispatchers.Default) { withTimeout(timeout) { block() } }
}
