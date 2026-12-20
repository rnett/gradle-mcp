package dev.rnett.gradle.mcp.repl

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.ThrowableProxyUtil
import ch.qos.logback.core.read.ListAppender
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.TestFixturesBuildConfig
import dev.rnett.gradle.mcp.gradle.BundledJarProvider
import dev.rnett.gradle.mcp.gradle.DefaultBundledJarProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class ReplManagerTest {

    @TempDir
    lateinit var tempDir: Path

    private val config1 = ReplConfig(classpath = listOf("a.jar"))
    private val config2 = ReplConfig(classpath = listOf("b.jar"))

    /** A worker that reports ready and then runs until its stdin closes. */
    private val runningWorker = """
        public class ReplWorker {
            public static void main(String[] args) throws Exception {
                System.out.println("Hello from stdout");
                System.err.println("Hello from stderr");
                $READY_JAVA
                while (System.in.read() != -1) { }
            }
        }
    """.trimIndent()

    private fun managerWithWorker(javaCode: String, name: String = "repl-worker"): DefaultReplManager {
        val jarPath = tempDir.resolve("$name.jar")
        compileWorkerJar(tempDir, jarPath, javaCode)

        val provider = mockk<BundledJarProvider>()
        every { provider.extractJar(any()) } returns jarPath

        return DefaultReplManager(provider)
    }

    private fun createManager(): DefaultReplManager = managerWithWorker(runningWorker)

    private fun ReplManager.run(sessionId: String, code: String, stopAfter: Duration? = null) =
        with(ProgressReporter.NONE) { runSnippet(sessionId, code, stopAfter) }

    @Test
    fun `startSession creates new process when none exists`() = runTest {
        val manager = createManager()
        try {
            val started = manager.startSession("session1", config1, "java", emptyList())
            assertTrue(started.process.isAlive)
            assertEquals(emptyList(), started.setupDiagnostics)
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun `getSession returns same process for same session`() = runTest {
        val manager = createManager()
        val process1 = manager.startSession("session1", config1, "java", emptyList()).process
        val status = manager.getSession("session1")

        try {
            assert(status is ReplSession.Running)
            assert(process1 === (status as ReplSession.Running).process)
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun `startSession replaces existing process`() = runTest {
        val manager = createManager()
        try {
            val process1 = manager.startSession("session1", config1, "java", emptyList()).process
            val process2 = manager.startSession("session1", config2, "java", emptyList()).process

            kotlin.test.assertNotSame(process1, process2)
            kotlin.test.assertFalse(process1.isAlive)
            kotlin.test.assertTrue(process2.isAlive)
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun `getSession returns null for non-existent session`() = runTest {
        val manager = createManager()
        assert(manager.getSession("session1") == null)
        manager.closeAll()
    }

    @Test
    fun `terminateSession kills the process`() = runTest {
        val manager = createManager()
        val process = manager.startSession("session1", config1, "java", emptyList()).process

        manager.terminateSession("session1")
        assert(!process.isAlive)
    }

    @Test
    fun `terminateSession kills the worker's child processes`() = runTest {
        val childPidFile = tempDir.resolve("child.pid")
        val manager = managerWithWorker(
            """
            import java.nio.file.*;
            public class ReplWorker {
                public static void main(String[] args) throws Exception {
                    if (args.length > 0) { Thread.sleep(60_000); return; }
                    Process child = new ProcessBuilder(ProcessHandle.current().info().command().get(), "-cp", System.getProperty("java.class.path"), "ReplWorker", "child").start();
                    Files.writeString(Paths.get("${childPidFile.toString().replace("\\", "/")}"), Long.toString(child.pid()));
                    $READY_JAVA
                    while (System.in.read() != -1) { }
                }
            }
            """.trimIndent(), "repl-worker-child"
        )
        // With -Xrs the worker dies on SIGTERM at once instead of running the JVM's shutdown, so on Linux and macOS
        // its child is handed to another parent straight away, as it would be after any worker that exits quickly.
        manager.startSession("session1", config1.copy(env = mapOf("JAVA_TOOL_OPTIONS" to "-Xrs")), "java", emptyList())
        val child = ProcessHandle.of(childPidFile.toFile().readText().toLong()).orElseThrow()
        try {
            manager.terminateSession("session1")
            child.onExit().completeOnTimeout(child, 10, java.util.concurrent.TimeUnit.SECONDS).get()
            assertFalse(child.isAlive, "the worker's child process is still running")
        } finally {
            child.destroyForcibly()
            manager.closeAll()
        }
    }

    @Test
    fun `closeAll kills all processes`() = runTest {
        val manager = createManager()
        val process1 = manager.startSession("session1", config1, "java", emptyList()).process
        val process2 = manager.startSession("session2", config1, "java", emptyList()).process

        manager.closeAll()

        assert(!process1.isAlive)
        assert(!process2.isAlive)
    }

    @Test
    fun `startSession returns what the compiler reported while setting up`() = runTest {
        val manager = managerWithWorker(
            """
            public class ReplWorker {
                public static void main(String[] args) throws Exception {
                    System.out.println("${ReplResponse.RPC_PREFIX}{\"type\":\"dev.rnett.gradle.mcp.repl.ReplResponse.Ready\",\"diagnostics\":[\"ERROR: plugin x failed to load\"]}");
                    System.out.flush();
                    while (System.in.read() != -1) { }
                }
            }
            """.trimIndent()
        )
        try {
            val started = manager.startSession("session1", config1, "java", emptyList())
            assertEquals(listOf("ERROR: plugin x failed to load"), started.setupDiagnostics)
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun `startSession fails with the worker's message when its setup fails, leaving no worker`() = runTest {
        val manager = managerWithWorker(
            """
            public class ReplWorker {
                public static void main(String[] args) {
                    System.out.println("${ReplResponse.RPC_PREFIX}{\"type\":\"dev.rnett.gradle.mcp.repl.ReplResponse.Result.InternalError\",\"message\":\"no compiler on the classpath\"}");
                    System.out.flush();
                    System.exit(2);
                }
            }
            """.trimIndent()
        )
        try {
            val failure = assertFailsWith<ReplStartException> { manager.startSession("session1", config1, "java", emptyList()) }
            assertEquals("no compiler on the classpath", failure.message)
            assertNull(manager.getSession("session1"))
        } finally {
            manager.closeAll()
        }
    }

    // The worker's libraries, from this JVM's classpath, without the Kotlin compiler the project's Gradle would resolve.
    private val workerLibrariesWithoutCompiler = listOf(Unit::class.java, kotlinx.serialization.json.Json::class.java, kotlinx.serialization.KSerializer::class.java, kotlinx.coroutines.CoroutineScope::class.java)
        .map { java.io.File(it.protectionDomain.codeSource.location.toURI()).absolutePath }
        .distinct()

    @Test
    fun `the real worker without a compiler on its classpath fails to start with its message, leaving no worker`() = runTest {
        val java = ProcessHandle.current().info().command().get()
        val manager = DefaultReplManager(DefaultBundledJarProvider(tempDir))
        try {
            val failure = assertFailsWith<ReplStartException> { manager.startSession("session1", config1, java, workerLibrariesWithoutCompiler) }
            assertTrue(failure.message!!.startsWith("The REPL worker couldn't set up Kotlin's REPL: java.lang.NoClassDefFoundError"), failure.message)
            assertNull(manager.getSession("session1"))
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun `the real worker failing to link Kotlin newer than its own says to update gradle-mcp`() = runTest {
        // The missing compiler classes fail setup with a NoClassDefFoundError, the LinkageError a changed REPL API would throw.
        val newerKotlin = "99.0.0"
        val java = ProcessHandle.current().info().command().get()
        val manager = DefaultReplManager(DefaultBundledJarProvider(tempDir))
        try {
            val failure = assertFailsWith<ReplStartException> {
                manager.startSession("session1", config1.copy(kotlinVersion = newerKotlin), java, workerLibrariesWithoutCompiler)
            }
            assertTrue(failure.message!!.startsWith("Kotlin $newerKotlin is newer than this gradle-mcp supports (up to ${TestFixturesBuildConfig.KOTLIN_VERSION})"), failure.message)
            assertNull(manager.getSession("session1"))
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun `startSession fails with its exit and output when the worker exits before it's ready`() = runTest {
        val manager = managerWithWorker(
            """
            public class ReplWorker {
                public static void main(String[] args) {
                    System.err.println("Error: could not find or load main class");
                    System.exit(3);
                }
            }
            """.trimIndent()
        )
        try {
            val failure = assertFailsWith<ReplStartException> { manager.startSession("session1", config1, "java", emptyList()) }
            assertTrue(failure.message!!.contains("exit code 3"), failure.message)
            assertNull(manager.getSession("session1"))
        } finally {
            manager.closeAll()
        }
    }

    /** A worker that reports ready, unless started with [NEVER_READY_ENV] set, and then runs until its stdin closes. */
    private val setupWorker = """
        public class ReplWorker {
            public static void main(String[] args) throws Exception {
                if (System.getenv("$NEVER_READY_ENV") == null) { $READY_JAVA }
                while (System.in.read() != -1) { }
            }
        }
    """.trimIndent()

    private val neverReady = config1.copy(env = mapOf(NEVER_READY_ENV to "1"))

    /** Waits until a start has put a worker under [sessionId], and returns it. */
    private suspend fun workerUnder(manager: ReplManager, sessionId: String): Process = withContext(Dispatchers.Default) {
        withTimeout(30.seconds) {
            var session = manager.getSession(sessionId)
            while (session !is ReplSession.Running) {
                delay(10)
                session = manager.getSession(sessionId)
            }
            session.process
        }
    }

    @Test
    fun `a start cancelled while its worker sets up ends the worker and forgets the session`() = runTest {
        val manager = managerWithWorker(setupWorker, "repl-worker-setup")
        try {
            val start = async(Dispatchers.Default) { manager.startSession("session1", neverReady, "java", emptyList()) }
            val worker = workerUnder(manager, "session1")

            start.cancelAndJoin()

            assertFalse(worker.isAlive, "the cancelled start's worker is still running")
            assertNull(manager.getSession("session1"))
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun `a start replaced while its worker sets up fails, and the later start's session stays`() = runTest {
        val manager = managerWithWorker(setupWorker, "repl-worker-setup")
        try {
            val earlier = async(Dispatchers.Default) { assertFailsWith<ReplStartException> { manager.startSession("session1", neverReady, "java", emptyList()) } }
            val earlierWorker = workerUnder(manager, "session1")

            val later = manager.startSession("session1", config1, "java", emptyList()).process

            val failure = withContext(Dispatchers.Default) { withTimeout(10.seconds) { earlier.await() } }
            assertTrue(failure.message!!.startsWith("The REPL session was restarted by `start`"), failure.message)
            assertFalse(earlierWorker.isAlive, "the replaced start's worker is still running")
            assertTrue(later.isAlive, "the later start's worker was ended")
            assertSame(later, assertIs<ReplSession.Running>(manager.getSession("session1")).process)
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun `two starts sent together on one ID leave only the session's worker running`() = runTest {
        val manager = managerWithWorker(setupWorker, "repl-worker-setup")
        try {
            // A start that loses the race either fails, or returns a worker the other start then replaces.
            val started = List(2) {
                async(Dispatchers.Default) {
                    try {
                        manager.startSession("session1", config1, "java", emptyList()).process
                    } catch (_: ReplStartException) {
                        null
                    }
                }
            }.awaitAll()

            val current = assertIs<ReplSession.Running>(manager.getSession("session1")).process
            assertTrue(started.filterNotNull().none { it !== current && it.isAlive }, "a worker no session holds is still running")
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun `an undecodable worker line is logged without its content`() = runTest {
        val sentinel = "GMCP-LOG-SENTINEL"
        val manager = managerWithWorker(
            """
            public class ReplWorker {
                public static void main(String[] args) throws Exception {
                    System.out.println("${ReplResponse.RPC_PREFIX}{\"type\":\"dev.rnett.gradle.mcp.repl.ReplResponse.Ready\",\"diagnostics\":[\"$sentinel\"],}");
                    $READY_JAVA
                    while (System.in.read() != -1) { }
                }
            }
            """.trimIndent()
        )
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val logger = LoggerFactory.getLogger(DefaultReplManager::class.java) as Logger
        logger.addAppender(appender)
        try {
            // The worker's lines are read in order, so the bad one is handled before the session is ready.
            manager.startSession("session1", config1, "java", emptyList())
            val logged = appender.list.map { event -> event.formattedMessage + event.throwableProxy?.let { "\n" + ThrowableProxyUtil.asString(it) }.orEmpty() }
            assertTrue(logged.any { it.startsWith("Failed to decode REPL RPC message") }, logged.joinToString("\n"))
            assertTrue(logged.none { sentinel in it }, logged.joinToString("\n"))
        } finally {
            logger.detachAppender(appender)
            manager.closeAll()
        }
    }

    @Test
    fun `raw worker output is logged by size only but kept for the exit message`() = runTest {
        val outSentinel = "GMCP-RAW-STDOUT-SENTINEL"
        val errSentinel = "GMCP-RAW-STDERR-SENTINEL"
        val manager = managerWithWorker(
            """
            public class ReplWorker {
                public static void main(String[] args) throws Exception {
                    System.out.println("$outSentinel");
                    System.err.println("$errSentinel");
                    System.err.flush();
                    $READY_JAVA
                    Thread.sleep(500);
                    System.exit(3);
                }
            }
            """.trimIndent(), "repl-worker-raw-output"
        )
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val logger = LoggerFactory.getLogger(DefaultReplManager::class.java) as Logger
        logger.addAppender(appender)
        try {
            manager.startSession("session1", config1, "java", emptyList()).process.waitFor()

            val error = assertIs<ReplResponse.Result.InternalError>(manager.run("session1", "1 + 1").toList().single())
            assertTrue("exit code 3" in error.message, error.message)
            assertTrue("STDOUT: $outSentinel" in error.message, error.message)
            assertTrue("STDERR: $errSentinel" in error.message, error.message)

            val stdoutLine = "REPL worker stdout line of ${outSentinel.length} characters"
            val stderrLine = "REPL worker stderr line of ${errSentinel.length} characters"
            var logged: List<String> = emptyList()
            withContext(Dispatchers.Default) {
                withTimeoutOrNull(5.seconds) {
                    while (true) {
                        logged = appender.list.toList().map { it.formattedMessage }
                        if (stdoutLine in logged && stderrLine in logged) break
                        delay(50)
                    }
                }
            }
            assertTrue(stdoutLine in logged, logged.joinToString("\n"))
            assertTrue(stderrLine in logged, logged.joinToString("\n"))
            assertTrue(logged.none { outSentinel in it || errSentinel in it }, logged.joinToString("\n"))
        } finally {
            logger.detachAppender(appender)
            manager.closeAll()
        }
    }

    @Test
    fun `getSession returns terminated status for finished process`() = runTest {
        val exitManager = managerWithWorker(
            """
            public class ReplWorker {
                public static void main(String[] args) {
                    System.out.println("Hello from stdout");
                    $READY_JAVA
                }
            }
            """.trimIndent(), "repl-worker-exit"
        )
        exitManager.startSession("session1", config1, "java", emptyList())

        // Wait for it to exit
        var status: ReplSession? = null
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < 10000) {
            status = exitManager.getSession("session1")
            if (status is ReplSession.Terminated) break
            delay(100)
        }

        assert(status is ReplSession.Terminated)
        assert((status as ReplSession.Terminated).exitCode == 0)

        // An exited session stays known, so it can be restarted under its ID
        assert(exitManager.getSession("session1") is ReplSession.Terminated)

        exitManager.terminateSession("session1")
        assert(exitManager.getSession("session1") == null)

        exitManager.closeAll()
    }

    @Test
    fun `sendRequest on a worker that idled out says it ended after 15 idle minutes`() = runTest {
        val manager = managerWithWorker(
            """
            public class ReplWorker {
                public static void main(String[] args) {
                    $READY_JAVA
                    System.exit(${ReplResponse.IDLE_EXIT_CODE});
                }
            }
            """.trimIndent(), "repl-worker-idle"
        )
        try {
            val process = manager.startSession("session1", config1, "java", emptyList()).process
            process.waitFor()

            val responses = manager.run("session1", "1 + 1").toList()

            val error = responses.single() as ReplResponse.Result.InternalError
            kotlin.test.assertEquals(
                "The REPL session ended after 15 idle minutes. Call `start` with its `sessionId` to bring it back with fresh state.",
                error.message
            )
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun `sendRequest communicates with process via RPC prefix`() = runTest {
        val manager = managerWithWorker(
            """
            import java.util.Scanner;
            public class ReplWorker {
                public static void main(String[] args) {
                    System.out.println("Starting ReplWorkerTest");
                    Scanner scanner = new Scanner(System.in);
                    if (scanner.hasNextLine()) {
                        scanner.nextLine(); // read config
                    }
                    $READY_JAVA
                    while (scanner.hasNextLine()) {
                        String line = scanner.nextLine();
                        System.out.println("Received line: " + line);
                        if (line.startsWith("${ReplResponse.RPC_PREFIX}")) {
                           if (line.contains("print 1")) {
                              System.out.println("${ReplResponse.RPC_PREFIX}{\"type\":\"dev.rnett.gradle.mcp.repl.ReplResponse.Output.Stdout\",\"data\":\"1\"}");
                              System.out.flush();
                           }
                           if (line.contains("result 2")) {
                              System.out.println("${ReplResponse.RPC_PREFIX}{\"type\":\"dev.rnett.gradle.mcp.repl.ReplResponse.Result.Success\",\"data\":{\"value\":\"2\",\"mime\":\"text/plain\"}}");
                              System.out.flush();
                           }
                        }
                    }
                }
            }
            """.trimIndent(), "repl-worker-rpc"
        )
        manager.startSession("session1", config1, "java", emptyList())

        val responses = manager.run("session1", "print 1\nresult 2").toList()

        assert(responses.size == 2)
        assert(responses[0] is ReplResponse.Output.Stdout)
        val output = responses[0] as ReplResponse.Output.Stdout
        assert(output.data == "1")

        assert(responses[1] is ReplResponse.Result.Success)
        val result = responses[1] as ReplResponse.Result.Success
        assert(result.data.value == "2")

        manager.closeAll()
    }

    /**
     * Answers a snippet with its code as the value, after a moment. `hang-stoppable` and `hang-stubborn` print `started` and run until
     * cancelled; a cancel stops only the first, which answers with `cancelled result`.
     */
    private val snippetWorker = """
        import java.util.Scanner;
        public class ReplWorker {
            static void send(String json) { System.out.println("${ReplResponse.RPC_PREFIX}" + json); System.out.flush(); }
            static void result(String value) { send("{\"type\":\"dev.rnett.gradle.mcp.repl.ReplResponse.Result.Success\",\"data\":{\"value\":\"" + value + "\",\"mime\":\"text/plain\"}}"); }
            public static void main(String[] args) throws Exception {
                Scanner scanner = new Scanner(System.in);
                if (scanner.hasNextLine()) scanner.nextLine(); // config
                $READY_JAVA
                String running = null;
                while (scanner.hasNextLine()) {
                    String line = scanner.nextLine();
                    if (line.contains("ReplRequest.Cancel")) {
                        if ("hang-stoppable".equals(running)) result("cancelled result");
                        running = null;
                    } else if (line.contains("ReplRequest.Run")) {
                        String code = line.substring(line.indexOf("\"code\":\"") + 8, line.lastIndexOf('"'));
                        if (code.startsWith("hang")) {
                            running = code;
                            send("{\"type\":\"dev.rnett.gradle.mcp.repl.ReplResponse.Output.Stdout\",\"data\":\"started\"}");
                        } else {
                            Thread.sleep(200);
                            result(code);
                        }
                    }
                }
            }
        }
    """.trimIndent()

    private fun success(value: String) = ReplResponse.Result.Success(ReplResponse.Data(value))

    /** Runs [code] until its snippet prints, as the stand-in's `hang` snippets do once running, in a job the test then cancels or awaits. */
    private suspend fun CoroutineScope.runUntilStarted(manager: ReplManager, code: String): Deferred<List<ReplResponse>> {
        val started = CompletableDeferred<Unit>()
        val run = async(Dispatchers.Default) {
            manager.run("session1", code).onEach { if (it is ReplResponse.Output.Stdout) started.complete(Unit) }.toList()
        }
        withContext(Dispatchers.Default) { withTimeout(30.seconds) { started.await() } }
        return run
    }

    @Test
    fun `two runs sent together each get their own result`() = runTest {
        val manager = managerWithWorker(snippetWorker, "repl-worker-snippets")
        try {
            manager.startSession("session1", config1, "java", emptyList())

            val results = listOf("first", "second").map { code -> async(Dispatchers.Default) { manager.run("session1", code).toList() } }.awaitAll()

            assertEquals(listOf(listOf(success("first")), listOf(success("second"))), results)
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun `a cancelled run stops its snippet before the next run sends its own`() = runTest {
        val manager = managerWithWorker(snippetWorker, "repl-worker-snippets")
        try {
            manager.startSession("session1", config1, "java", emptyList())

            // The cancelled run's job ends only once the worker has answered the cancel.
            runUntilStarted(manager, "hang-stoppable").cancelAndJoin()

            assertEquals(listOf(success("next")), manager.run("session1", "next").toList())
            assertTrue(manager.getSession("session1") is ReplSession.Running)
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun `a cancelled snippet that won't stop ends its worker, and the session says why`() = runTest {
        val manager = managerWithWorker(snippetWorker, "repl-worker-snippets")
        try {
            val worker = manager.startSession("session1", config1, "java", emptyList()).process

            runUntilStarted(manager, "hang-stubborn").cancelAndJoin()

            assertFalse(worker.isAlive, "the worker of a snippet that didn't stop should be ended")
            assertTrue(manager.getSession("session1") is ReplSession.Terminated, "the session should keep its ID")
            val error = manager.run("session1", "next").toList().single() as ReplResponse.Result.InternalError
            assertTrue(error.message.startsWith("The REPL session ended because a cancelled snippet didn't stop within 5 seconds"), error.message)
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun `a snippet still running at the bound is stopped, keeping what it printed, and the session goes on`() = runTest {
        val manager = managerWithWorker(snippetWorker, "repl-worker-snippets")
        try {
            manager.startSession("session1", config1, "java", emptyList())

            val printed = mutableListOf<ReplResponse>()
            val stopped = assertFailsWith<ReplSnippetStoppedException> {
                withContext(Dispatchers.Default) { manager.run("session1", "hang-stoppable", stopAfter = 2.seconds).collect { printed += it } }
            }

            assertTrue(stopped.message!!.startsWith("The snippet was still running after the time this client allows a call, so it was stopped"), stopped.message)
            assertEquals(listOf<ReplResponse>(ReplResponse.Output.Stdout("started")), printed)
            assertEquals(listOf(success("next")), manager.run("session1", "next").toList())
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun `a snippet that won't stop at the bound ends its session, and both runs say why`() = runTest {
        val manager = managerWithWorker(snippetWorker, "repl-worker-snippets")
        try {
            val worker = manager.startSession("session1", config1, "java", emptyList()).process

            val stopped = assertFailsWith<ReplSnippetStoppedException> {
                withContext(Dispatchers.Default) { manager.run("session1", "hang-stubborn", stopAfter = 2.seconds).toList() }
            }

            val endedMessage = "The REPL session ended because a snippet still running after the time the client allows a call didn't stop within 5 seconds"
            assertTrue(stopped.message!!.startsWith(endedMessage), stopped.message)
            assertFalse(worker.isAlive, "the worker of a snippet that didn't stop should be ended")
            val next = manager.run("session1", "next").toList().single() as ReplResponse.Result.InternalError
            assertTrue(next.message.startsWith(endedMessage), next.message)
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun `restarting or stopping a session answers the snippet running in it`() = runTest {
        val manager = managerWithWorker(snippetWorker, "repl-worker-snippets")
        try {
            manager.startSession("session1", config1, "java", emptyList())

            val restarted = runUntilStarted(manager, "hang-stubborn")
            manager.startSession("session1", config1, "java", emptyList())
            val restartedError = withContext(Dispatchers.Default) { withTimeout(10.seconds) { restarted.await() } }.last() as ReplResponse.Result.InternalError
            assertEquals("The REPL session was restarted by `start` while this call was in progress, and now has fresh state.", restartedError.message)

            val stopped = runUntilStarted(manager, "hang-stubborn")
            manager.terminateSession("session1")
            val stoppedError = withContext(Dispatchers.Default) { withTimeout(10.seconds) { stopped.await() } }.last() as ReplResponse.Result.InternalError
            assertEquals("The REPL session was stopped with `stop` while this call was in progress.", stoppedError.message)
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun `a run that reads slowly gets every line its snippet printed`() = runTest {
        val lineCount = 5000
        val printedAll = tempDir.resolve("printed-all")
        val manager = managerWithWorker(
            """
            import java.nio.file.*;
            import java.util.Scanner;
            public class ReplWorker {
                public static void main(String[] args) throws Exception {
                    Scanner scanner = new Scanner(System.in);
                    if (scanner.hasNextLine()) scanner.nextLine(); // config
                    $READY_JAVA
                    if (scanner.hasNextLine()) {
                        scanner.nextLine();
                        for (int i = 0; i < $lineCount; i++) {
                            System.out.println("${ReplResponse.RPC_PREFIX}{\"type\":\"dev.rnett.gradle.mcp.repl.ReplResponse.Output.Stdout\",\"data\":\"line " + i + "\"}");
                        }
                        System.out.flush();
                        Files.writeString(Paths.get("${printedAll.toString().replace("\\", "/")}"), "");
                        System.out.println("${ReplResponse.RPC_PREFIX}{\"type\":\"dev.rnett.gradle.mcp.repl.ReplResponse.Result.Success\",\"data\":{\"value\":\"done\",\"mime\":\"text/plain\"}}");
                        System.out.flush();
                    }
                    while (System.in.read() != -1) { }
                }
            }
            """.trimIndent(), "repl-worker-flood"
        )
        try {
            manager.startSession("session1", config1, "java", emptyList())

            val responses = withContext(Dispatchers.Default) {
                var waited = false
                manager.run("session1", "flood").onEach {
                    // The first line is held until the worker has printed everything, or for a few seconds when the worker
                    // waits for this run to read: the run falls thousands of lines behind either way.
                    if (!waited) {
                        waited = true
                        withTimeoutOrNull(3.seconds) { while (!printedAll.toFile().exists()) delay(10) }
                    }
                }.toList()
            }

            assertEquals((0 until lineCount).map { "line $it" }, responses.filterIsInstance<ReplResponse.Output.Stdout>().map { it.data })
            assertEquals(success("done"), responses.last())
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun `sendRequest handles broken pipe gracefully when worker crashes`() = runTest {
        val manager = managerWithWorker(
            """
            public class ReplWorker {
                public static void main(String[] args) {
                    $READY_JAVA
                    System.exit(1);
                }
            }
            """.trimIndent(), "repl-worker-crash"
        )
        val process = manager.startSession("session1", config1, "java", emptyList()).process
        process.waitFor()

        val responses = manager.run("session1", "1 + 1").toList()

        assert(responses.size == 1)
        assert(responses[0] is ReplResponse.Result.InternalError)
        val error = responses[0] as ReplResponse.Result.InternalError
        assert(error.message.contains("terminated unexpectedly with exit code 1"))

        manager.closeAll()
    }

    private companion object {
        const val NEVER_READY_ENV = "STAND_IN_NEVER_READY"
    }
}
