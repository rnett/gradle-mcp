package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.BuildConfig
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import dev.rnett.gradle.mcp.gradle.BundledJarProvider
import dev.rnett.gradle.mcp.gradle.GradleProjectRoot
import dev.rnett.gradle.mcp.gradle.build.BoundedWait
import dev.rnett.gradle.mcp.repl.DefaultReplManager
import dev.rnett.gradle.mcp.repl.READY_JAVA
import dev.rnett.gradle.mcp.repl.ReplConfig
import dev.rnett.gradle.mcp.repl.ReplConfigWithJava
import dev.rnett.gradle.mcp.repl.ReplEnvironmentService
import dev.rnett.gradle.mcp.repl.ReplManager
import dev.rnett.gradle.mcp.repl.ReplResponse
import dev.rnett.gradle.mcp.repl.ReplSession
import dev.rnett.gradle.mcp.repl.compileWorkerJar
import dev.rnett.gradle.mcp.utils.OS
import io.mockk.every
import io.mockk.mockk
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.koin.core.module.Module
import org.koin.dsl.module
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlin.io.path.absolutePathString
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration

/**
 * Sessions addressed by ID, against a stand-in worker that answers every snippet with `ok`, or exits as an idle worker would when started with [IDLE_ENV] set.
 */
class ReplSessionsToolTest : BaseMcpServerTest() {

    private class FakeReplEnvironmentService : ReplEnvironmentService {
        var resolveCount = 0
        var failure: String? = null

        context(progress: ProgressReporter)
        override suspend fun resolveReplEnvironment(
            projectRoot: GradleProjectRoot,
            projectPath: String,
            sourceSet: String,
            additionalDependencies: List<String>,
            handOffAfter: Duration?
        ): BoundedWait<ReplConfigWithJava> {
            resolveCount++
            failure?.let { throw RuntimeException(it) }
            return BoundedWait.Finished(ReplConfigWithJava(ReplConfig(), "java", emptyList()))
        }
    }

    private val environmentService = FakeReplEnvironmentService()

    /** The config of each worker started, in order. */
    private val startedConfigs = CopyOnWriteArrayList<ReplConfig>()

    private val replManager: ReplManager get() = server.koin.get()

    override fun createTestModules(): List<Module> = super.createTestModules() + module {
        single<ReplEnvironmentService> { environmentService }
        single<ReplManager> {
            val jar = tempDir.resolve("stand-in-worker.jar")
            compileWorkerJar(
                tempDir, jar, """
                import java.util.Scanner;
                public class ReplWorker {
                    public static void main(String[] args) {
                        Scanner scanner = new Scanner(System.in);
                        if (scanner.hasNextLine()) scanner.nextLine(); // config
                        if (System.getenv("$SETUP_FAILURE_ENV") != null) {
                            System.out.println("${ReplResponse.RPC_PREFIX}{\"type\":\"dev.rnett.gradle.mcp.repl.ReplResponse.Result.InternalError\",\"message\":\"setup failed\"}");
                            System.out.flush();
                            System.exit(2);
                        }
                        if (System.getenv("$PATH_KEYS_ENV") != null) {
                            String keys = String.join(",", new java.util.TreeSet<>(System.getenv().keySet().stream().filter(k -> k.equalsIgnoreCase("PATH")).toList()));
                            System.out.println("${ReplResponse.RPC_PREFIX}{\"type\":\"dev.rnett.gradle.mcp.repl.ReplResponse.Result.InternalError\",\"message\":\"" + keys + "\"}");
                            System.out.flush();
                            System.exit(2);
                        }
                        if (System.getenv("$ENV_KEYS_ENV") != null) {
                            String keys = String.join(",", new java.util.TreeSet<>(System.getenv().keySet()));
                            System.out.println("${ReplResponse.RPC_PREFIX}{\"type\":\"dev.rnett.gradle.mcp.repl.ReplResponse.Result.InternalError\",\"message\":\"" + keys + "\"}");
                            System.out.flush();
                            System.exit(2);
                        }
                        if (System.getenv("$DIAGNOSTIC_ENV") != null) {
                            System.out.println("${ReplResponse.RPC_PREFIX}{\"type\":\"dev.rnett.gradle.mcp.repl.ReplResponse.Ready\",\"diagnostics\":[\"ERROR: plugin x failed to load\"]}");
                            System.out.flush();
                        } else {
                            $READY_JAVA
                        }
                        if (System.getenv("$IDLE_ENV") != null) System.exit(${ReplResponse.IDLE_EXIT_CODE});
                        while (scanner.hasNextLine()) {
                            if (scanner.nextLine().startsWith("${ReplResponse.RPC_PREFIX}")) {
                                System.out.println("${ReplResponse.RPC_PREFIX}{\"type\":\"dev.rnett.gradle.mcp.repl.ReplResponse.Result.Success\",\"data\":{\"value\":\"ok\",\"mime\":\"text/plain\"}}");
                                System.out.flush();
                            }
                        }
                    }
                }
            """.trimIndent()
            )
            val provider = mockk<BundledJarProvider>()
            every { provider.extractJar(any()) } returns jar
            val manager = DefaultReplManager(provider)
            object : ReplManager by manager {
                override suspend fun startSession(sessionId: String, config: ReplConfig, javaExecutable: String, workerClasspath: List<String>) =
                    manager.startSession(sessionId, config, javaExecutable, workerClasspath).also { startedConfigs += config }
            }
        }
    }

    private suspend fun call(vararg args: Pair<String, Any>): CallToolResult =
        server.client.callTool(ToolNames.REPL, mapOf(*args)) as CallToolResult

    private val CallToolResult.text get() = content.filterIsInstance<TextContent>().joinToString("\n") { it.text!! }

    private suspend fun start(sessionId: String? = null, env: Map<String, String> = emptyMap(), envSource: String? = null, valueClassFix: Boolean? = null): CallToolResult = call(
        *listOfNotNull(
            "command" to "start",
            sessionId?.let { "sessionId" to it },
            "projectRoot" to tempDir.toString(),
            "projectPath" to ":app",
            "sourceSet" to "main",
            "env" to env,
            envSource?.let { "envSource" to it },
            valueClassFix?.let { "valueClassFix" to it }
        ).toTypedArray()
    )

    private suspend fun startNew(env: Map<String, String> = emptyMap()): String {
        val result = start(env = env)
        assertTrue(result.text.startsWith("REPL session started with ID: "), "Expected a session to start, but got: ${result.text}")
        return result.text.substringAfter("ID: ")
    }

    private fun process(sessionId: String) = (replManager.getSession(sessionId) as ReplSession.Running).process

    private fun assertUnknownSession(result: CallToolResult, sessionId: String) {
        assertTrue(result.isError == true, "Expected an error, but got: ${result.text}")
        assertEquals("No REPL session has ID $sessionId. Call `start` without a `sessionId` to begin a new session.", result.text)
    }

    @Test
    fun `start mints short, distinct session IDs`() = runTest {
        val ids = listOf(startNew(), startNew())

        val pattern = Regex("s-[0-9a-z]{8}")
        assertTrue(ids.all { pattern.matches(it) }, "IDs not matching $pattern: $ids")
        assertNotEquals(ids[0], ids[1])
    }

    @Test
    fun `run and stop without an ID say to pass the one start returned`() = runTest {
        startNew()

        val run = call("command" to "run", "code" to "1")
        assertTrue(run.isError == true)
        assertEquals("`sessionId` is required for 'run'. Pass the ID `start` returned.", run.text)

        val stop = call("command" to "stop")
        assertTrue(stop.isError == true)
        assertEquals("`sessionId` is required for 'stop'. Pass the ID `start` returned.", stop.text)
    }

    @Test
    fun `an ID the server never minted is unknown to every command and start creates no session`() = runTest {
        val id = "made-up-id"

        assertUnknownSession(call("command" to "run", "sessionId" to id, "code" to "1"), id)
        assertUnknownSession(call("command" to "stop", "sessionId" to id), id)
        assertUnknownSession(start(sessionId = id), id)

        assertNull(replManager.getSession(id))
        assertEquals(0, environmentService.resolveCount)
    }

    @Test
    fun `a stopped session's ID is unknown to every command`() = runTest {
        val id = startNew()
        assertEquals("REPL session stopped.", call("command" to "stop", "sessionId" to id).text)

        assertUnknownSession(call("command" to "run", "sessionId" to id, "code" to "1"), id)
        assertUnknownSession(call("command" to "stop", "sessionId" to id), id)
        assertUnknownSession(start(sessionId = id), id)
        assertNull(replManager.getSession(id))
    }

    @Test
    fun `start with one session's ID leaves another session running`() = runTest {
        val first = startNew()
        val second = startNew()
        val secondProcess = process(second)
        val firstProcess = process(first)

        val restart = start(sessionId = first)
        assertEquals("REPL session restarted with ID: $first", restart.text)

        assertTrue(process(first) !== firstProcess, "The first session should have a new worker")
        assertSame(secondProcess, process(second), "The second session's worker should be untouched")
        assertEquals("ok", call("command" to "run", "sessionId" to second, "code" to "1").text)
    }

    @Test
    fun `a failed resolve on restart leaves the session usable`() = runTest {
        val id = startNew()
        val worker = process(id)

        environmentService.failure = "resolve failed"
        val restart = start(sessionId = id)
        assertTrue(restart.isError == true)
        assertEquals("resolve failed", restart.text)

        assertSame(worker, process(id))
        assertEquals("ok", call("command" to "run", "sessionId" to id, "code" to "1").text)
    }

    @Test
    fun `a session whose worker idled out says so and restarts under its ID`() = runTest {
        val id = startNew(env = mapOf(IDLE_ENV to "1"))
        val worker = (replManager.getSession(id) as? ReplSession.Running)?.process
        worker?.waitFor(30, TimeUnit.SECONDS)

        val run = call("command" to "run", "sessionId" to id, "code" to "1")
        assertTrue(run.isError == true)
        assertTrue(run.text.contains("The REPL session ended after 15 idle minutes."), "Expected the idle message, but got: ${run.text}")

        assertEquals("REPL session restarted with ID: $id", start(sessionId = id).text)
        assertEquals("ok", call("command" to "run", "sessionId" to id, "code" to "1").text)
    }

    @Test
    fun `start gives the worker the value-class fix's jar unless the agent turns the fix off`() = runTest {
        val id = startNew()
        val fixJar = startedConfigs.last().valueClassFixPlugin
        val expectedJar = server.koin.get<BundledJarProvider>().extractJar(BuildConfig.REPL_VALUE_CLASS_FIX_JAR).absolutePathString()
        assertEquals(expectedJar, fixJar)
        val registrar = ZipFile(fixJar).use { zip ->
            zip.getInputStream(zip.getEntry("META-INF/services/org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar")).reader().readText().trim()
        }
        assertEquals("dev.rnett.gradle.mcp.repl.ValueClassFixRegistrar", registrar)

        assertEquals("REPL session restarted with ID: $id", start(sessionId = id, valueClassFix = false).text)
        assertNull(startedConfigs.last().valueClassFixPlugin)
    }

    @Test
    fun `start shows what the compiler reported while setting up`() = runTest {
        val result = start(env = mapOf(DIAGNOSTIC_ENV to "1"))
        assertTrue(result.isError != true, "Expected the session to start, but got: ${result.text}")
        assertTrue(result.text.startsWith("REPL session started with ID: "), result.text)
        assertTrue(result.text.endsWith("Kotlin's compiler reported while setting up:\nERROR: plugin x failed to load"), result.text)
    }

    @Test
    fun `start fails with the worker's message when its setup fails`() = runTest {
        val result = start(env = mapOf(SETUP_FAILURE_ENV to "1"))
        assertTrue(result.isError == true, "Expected an error, but got: ${result.text}")
        assertEquals("setup failed", result.text)
    }

    @Test
    @Tag("os")
    fun `an agent's variable replaces an inherited one differing in case on Windows and sits beside it elsewhere`() = runTest {
        val inheritedKey = System.getenv().keys.first { it.equals("PATH", ignoreCase = true) }
        val agentKey = if (inheritedKey == "PATH") "Path" else "PATH"

        // The stand-in fails its setup with the names of the PATH variables it sees.
        val result = start(env = mapOf(PATH_KEYS_ENV to "1", agentKey to System.getenv(inheritedKey)))

        val expected = if (OS.isWindows) agentKey else listOf(inheritedKey, agentKey).sorted().joinToString(",")
        assertEquals(expected, result.text)
    }

    @Test
    fun `envSource NONE starts the worker with only the agent's variables`() = runTest {
        // The stand-in fails its setup with the names of all the variables it sees.
        val result = start(env = mapOf(ENV_KEYS_ENV to "1"), envSource = "NONE")

        // Java sets SystemRoot for every process it starts on Windows.
        val keys = result.text.split(",").filterNot { OS.isWindows && it.equals("SystemRoot", ignoreCase = true) }
        assertEquals(listOf(ENV_KEYS_ENV), keys)
    }

    companion object {
        private const val ENV_KEYS_ENV = "STAND_IN_ENV_KEYS"
        private const val PATH_KEYS_ENV = "STAND_IN_PATH_KEYS"
        private const val IDLE_ENV = "STAND_IN_IDLE_EXIT"
        private const val DIAGNOSTIC_ENV = "STAND_IN_DIAGNOSTIC"
        private const val SETUP_FAILURE_ENV = "STAND_IN_SETUP_FAILURE"
    }
}
