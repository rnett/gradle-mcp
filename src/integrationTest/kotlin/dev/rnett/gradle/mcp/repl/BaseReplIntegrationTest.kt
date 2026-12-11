package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.PRINTLN
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.fixtures.gradle.GradleProjectFixture
import dev.rnett.gradle.mcp.fixtures.gradle.withTestGradleDefaults
import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import dev.rnett.gradle.mcp.gradle.BuildManager
import dev.rnett.gradle.mcp.gradle.DefaultGradleProvider
import dev.rnett.gradle.mcp.gradle.GradleConnectionService
import dev.rnett.gradle.mcp.gradle.GradleProjectRoot
import dev.rnett.gradle.mcp.gradle.GradleProvider
import dev.rnett.gradle.mcp.gradle.build.BoundedWait
import dev.rnett.gradle.mcp.gradle.build.BuildExecutionService
import dev.rnett.gradle.mcp.tools.ToolNames
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.TestInstance
import org.koin.core.scope.Scope
import java.io.File
import java.nio.file.Files
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.minutes

/**
 * Base class for REPL integration tests.
 *
 * Runs one real MCP server per test class ([TestInstance.Lifecycle.PER_CLASS]): [setupAll] builds
 * the server once in `@BeforeAll` and [cleanupAll] stops the REPL sessions it started, closes the project, and
 * closes the server exactly once in `@AfterAll`. Because the server and its Koin modules are
 * class-scoped, the real [GradleProvider] and [SourcesService] registered as Koin `single`s are
 * class-scoped too, which satisfies the test-environment-optimization shared-provider/sources
 * requirement without extra machinery. Subclasses inherit this lifecycle: they override
 * [createProvider]/[createTestModule] as usual (and must keep `createProvider()` returning a real
 * `DefaultGradleProvider`, per testing-standards) and must NOT override `setupAll`/`cleanupAll`.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class BaseReplIntegrationTest : BaseMcpServerTest() {

    protected lateinit var project: GradleProjectFixture

    @BeforeAll
    fun setupAll() {
        tempDir = Files.createTempDirectory("gradle-mcp-test")
        super.setup()
    }

    @AfterAll
    fun cleanupAll() {
        runBlocking {
            startedSessions.forEach {
                try {
                    server.client.callTool(ToolNames.REPL, mapOf("command" to "stop", "sessionId" to it))
                } catch (e: Exception) {
                    // Ignore
                }
            }
            if (::project.isInitialized) {
                project.close()
            }
            super.cleanup()
        }
        try {
            tempDir.toFile().deleteRecursively()
        } catch (e: Exception) {
            // Ignore
        }
    }

    @BeforeEach
    override fun setup() {
        // Do nothing here, we call it in @BeforeAll
    }

    @AfterEach
    override fun cleanup() {
        // Do nothing here, we call it in @AfterAll
    }

    private val startedSessions = mutableSetOf<String>()

    /**
     * The class's session, which [runSnippet] and [runSnippetAndAssertImage] run in. [startRepl] restarts it under this ID, so the class keeps one JVM however many tests start it.
     */
    protected var sessionId: String? = null

    protected fun initProject(fixture: GradleProjectFixture) {
        project = fixture
    }

    /**
     * Starts a session, or restarts [sessionId] when given, and returns its ID. [cleanupAll] stops it.
     */
    protected suspend fun startSession(
        projectPath: String = ":",
        sourceSet: String = "main",
        additionalDependencies: List<String> = emptyList(),
        sessionId: String? = null,
        optIn: List<String> = emptyList()
    ): String {
        val startResponse = server.client.callTool(
            ToolNames.REPL, buildMap<String, Any> {
                put("command", "start")
                sessionId?.let { put("sessionId", it) }
                put("projectRoot", project.path().toString())
                put("projectPath", projectPath)
                put("sourceSet", sourceSet)
                put("additionalDependencies", additionalDependencies)
                put("optIn", optIn)
            }
        ) as CallToolResult
        val text = (startResponse.content.first() as TextContent).text!!
        assertTrue(text.matches(Regex("REPL session (re)?started with ID: .+")), "Expected REPL to start, but got: $text")
        return text.substringAfter("ID: ").also { startedSessions += it }
    }

    protected suspend fun startRepl(
        projectPath: String = ":",
        sourceSet: String = "main",
        additionalDependencies: List<String> = emptyList(),
        optIn: List<String> = emptyList()
    ) {
        sessionId = startSession(projectPath, sourceSet, additionalDependencies, sessionId, optIn)
    }

    /** What `start` resolves for [project]'s source set, without starting a session. */
    protected suspend fun resolveEnvironment(projectPath: String = ":", sourceSet: String = "main"): ReplConfigWithJava =
        with(ProgressReporter.PRINTLN) {
            val resolved = server.koin.get<ReplEnvironmentService>()
                .resolveReplEnvironment(GradleProjectRoot(project.pathString()), projectPath, sourceSet, emptyList(), handOffAfter = null)
            assertIs<BoundedWait.Finished<ReplConfigWithJava>>(resolved).value
        }

    protected suspend fun callRun(code: String, sessionId: String = this.sessionId!!): CallToolResult =
        server.client.callTool(
            ToolNames.REPL, mapOf(
                "command" to "run",
                "sessionId" to sessionId,
                "code" to code
            )
        ) as CallToolResult

    protected val CallToolResult.text: String get() = content.filterIsInstance<TextContent>().joinToString("\n") { it.text!! }

    /** A file no snippet has created yet, for [signalStarted] and [awaitStarted]. */
    protected fun startMarker(): File = Files.createTempFile(tempDir, "snippet-started", ".marker").toFile().also { it.delete() }

    /** A snippet statement that creates [marker], so a test knows the snippet is running. */
    protected fun signalStarted(marker: File): String = "java.io.File(\"${marker.absolutePath.replace("\\", "/")}\").createNewFile()"

    protected suspend fun awaitStarted(marker: File) = withContext(Dispatchers.Default) {
        withTimeout(2.minutes) {
            while (!marker.exists()) delay(20)
        }
    }

    /** Runs [code], which signals through [marker] that it's running, and cancels the call once it is, as a client does. */
    protected suspend fun runAndCancel(code: String, marker: File, sessionId: String = this.sessionId!!) = coroutineScope {
        val call = async(Dispatchers.Default) { callRun(code, sessionId) }
        awaitStarted(marker)
        call.cancelAndJoin()
    }

    override fun Scope.createProvider(): GradleProvider {
        return DefaultGradleProvider(
            connectionService = get<GradleConnectionService>(),
            executionService = get<BuildExecutionService>(),
            buildManager = get<BuildManager>()
        ).withTestGradleDefaults()
    }


    protected suspend fun runSnippetAndAssertImage(code: String, resourceName: String) {
        val response = callRun(code)
        assert(!response.isError!!) { "Snippet failed: ${response.content.joinToString { if (it is TextContent) it.text!! else "Image(${it})" }}" }

        val imageContent = response.content.filterIsInstance<ImageContent>().firstOrNull()
            ?: fail("Expected image content in response, but got: ${response.content}")

        ImageAssert.assertImage(imageContent.data, resourceName)
    }

    protected suspend fun runSnippet(code: String, sessionId: String = this.sessionId!!): String {
        val response = callRun(code, sessionId)
        assert(!response.isError!!) { "Snippet failed: ${response.content.joinToString { if (it is TextContent) it.text!! else "Image(${it})" }}" }

        return response.content.joinToString("\n") {
            when (it) {
                is TextContent -> it.text!!
                is ImageContent -> "Image(${it.mimeType})"
                else -> it.toString()
            }
        }
    }
}
