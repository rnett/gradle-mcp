package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.fixtures.gradle.testKotlinProject
import dev.rnett.gradle.mcp.tools.ToolNames
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Method
import io.modelcontextprotocol.kotlin.sdk.types.ProgressNotification
import io.modelcontextprotocol.kotlin.sdk.types.RequestMeta
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * What happens to a snippet while it runs: cancelling it, a second `run` beside it, ending its session under it, progress and the idle exit
 * (design/invariants.md, "A session has one snippet in flight").
 */
class ReplRunningSnippetIntegrationTest : BaseReplIntegrationTest() {

    @BeforeAll
    fun setupProject() = runBlocking {
        initProject(testKotlinProject { settings("rootProject.name = \"running-snippet-test\"") })
        startRepl()
    }

    private val replManager: ReplManager get() = server.koin.get()

    private fun process(sessionId: String) = (replManager.getSession(sessionId) as ReplSession.Running).process

    private fun assertSucceeded(result: CallToolResult, expected: String) {
        assertTrue(result.isError != true && expected in result.text, "Expected `$expected`, but got: ${result.text}")
    }

    @Test
    fun `a run sent right after cancelling a sleeping snippet gets its own result`() = runTest(timeout = 5.minutes) {
        val marker = startMarker()
        runAndCancel("println(\"from the cancelled snippet\"); ${signalStarted(marker)}; Thread.sleep(10_000); \"cancelled result\"", marker)

        val next = callRun("\"own result\"")
        assertSucceeded(next, "own result")
        assertFalse("cancelled" in next.text, "The next run got the cancelled snippet's output: ${next.text}")
    }

    @Test
    fun `a snippet longer than the idle limit keeps its session, and an idle session still ends`() = runTest(timeout = 5.minutes) {
        val environment = resolveEnvironment()
        val id = "s-idlelimit"
        // Started through the manager, since no argument of `start` reaches the idle limit; `start` would also pass the server's environment.
        val config = environment.config.copy(env = System.getenv(), idleLimitMillis = IDLE_LIMIT.inWholeMilliseconds)
        val worker = replManager.startSession(id, config, environment.javaExecutable, environment.workerClasspath).process
        try {
            assertSucceeded(callRun("Thread.sleep(${(IDLE_LIMIT * 3).inWholeMilliseconds}); \"long\"", id), "long")
            assertSucceeded(callRun("\"after the long snippet\"", id), "after the long snippet")

            val exited = withContext(Dispatchers.IO) { worker.waitFor(1, TimeUnit.MINUTES) }
            assertTrue(exited, "The session should end once idle past its limit")
            val idle = callRun("1", id)
            assertTrue(idle.isError == true && "The REPL session ended after 15 idle minutes." in idle.text, "Expected the idle message, but got: ${idle.text}")
        } finally {
            replManager.terminateSession(id)
        }
    }

    @Test
    fun `two quick runs sent together each get their own result`() = runTest(timeout = 5.minutes) {
        val results = listOf("first", "second").map { name ->
            async(Dispatchers.Default) { callRun("Thread.sleep(500); \"$name result\"") }
        }.awaitAll()

        assertSucceeded(results[0], "first result")
        assertFalse("second" in results[0].text, results[0].text)
        assertSucceeded(results[1], "second result")
        assertFalse("first" in results[1].text, results[1].text)
    }

    @Test
    fun `a run sent beside a long snippet is refused after its wait, and the long snippet still returns`() = runTest(timeout = 5.minutes) {
        val marker = startMarker()
        val sleeping = async(Dispatchers.Default) { callRun("${signalStarted(marker)}; Thread.sleep(15_000); \"slept\"") }
        awaitStarted(marker)

        val sent = TimeSource.Monotonic.markNow()
        val refused = callRun("\"refused\"")
        val waited = sent.elapsedNow()
        assertTrue(refused.isError == true && "is still running a snippet" in refused.text && "second session" in refused.text, "Expected the busy message, but got: ${refused.text}")
        assertTrue(waited >= 9.seconds, "The refused run should have waited ten seconds, but waited $waited")

        assertSucceeded(sleeping.await(), "slept")
    }

    @Test
    fun `a cancelled snippet that never waits ends its session without holding up another session`() = runTest(timeout = 10.minutes) {
        val id = startSession()
        val worker = process(id)
        val marker = startMarker()
        runAndCancel("${signalStarted(marker)}; while (true) {}", marker, id)

        // The cancelled run waits five seconds for its snippet before it ends the worker; another session's run doesn't wait on it.
        assertSucceeded(callRun("1 + 1"), "2")
        assertTrue(worker.isAlive, "The other session's run should finish while the cancelled run still waits for its snippet")

        val sent = TimeSource.Monotonic.markNow()
        val ended = callRun("1", id)
        assertTrue(ended.isError == true && "didn't stop within 5 seconds" in ended.text, "Expected the ended-after-cancel message, but got: ${ended.text}")
        assertTrue(sent.elapsedNow() < 9.seconds, "The ended-after-cancel message should come once the cancelled run ends the worker")
        assertFalse(worker.isAlive, "The busy loop's worker should be gone")

        startSession(sessionId = id)
        assertSucceeded(callRun("1 + 1", id), "2")
    }

    @Test
    fun `stop and restart during a running snippet answer the run in flight`() = runTest(timeout = 10.minutes) {
        val id = startSession()

        val restartMarker = startMarker()
        val restarted = async(Dispatchers.Default) { callRun("${signalStarted(restartMarker)}; Thread.sleep(Long.MAX_VALUE)", id) }
        awaitStarted(restartMarker)
        startSession(sessionId = id)
        val restartedResult = withContext(Dispatchers.Default) { withTimeout(10.seconds) { restarted.await() } }
        assertTrue(restartedResult.isError == true && "restarted by `start`" in restartedResult.text, "Expected the restarted message, but got: ${restartedResult.text}")

        val stopMarker = startMarker()
        val stopped = async(Dispatchers.Default) { callRun("${signalStarted(stopMarker)}; Thread.sleep(Long.MAX_VALUE)", id) }
        awaitStarted(stopMarker)
        server.client.callTool(ToolNames.REPL, mapOf("command" to "stop", "sessionId" to id))
        val stoppedResult = withContext(Dispatchers.Default) { withTimeout(10.seconds) { stopped.await() } }
        assertTrue(stoppedResult.isError == true && "stopped with `stop`" in stoppedResult.text, "Expected the stopped message, but got: ${stoppedResult.text}")
    }

    @Test
    fun `a long run sends progress while its snippet runs and a short one sends none`() = runTest(timeout = 5.minutes) {
        val messages = CopyOnWriteArrayList<Pair<String, String>>()
        val firstTick = CompletableDeferred<Unit>()
        val tick = Regex("""Running snippet \(1[56]s\)\.*""")
        server.client.setNotificationHandler<ProgressNotification>(Method.Defined.NotificationsProgress) {
            val message = it.params.message.orEmpty()
            messages += it.params.progressToken.toString() to message
            if (tick.matches(message)) firstTick.complete(Unit)
            CompletableDeferred(Unit)
        }

        fun runWithToken(code: String, token: String) = CallToolRequest(
            CallToolRequestParams(
                name = ToolNames.REPL,
                arguments = buildJsonObject {
                    put("command", "run")
                    put("sessionId", sessionId)
                    put("code", code)
                },
                meta = RequestMeta(buildJsonObject { put("progressToken", JsonPrimitive(token)) })
            )
        )

        assertSucceeded(server.client.callTool(runWithToken("Thread.sleep(17_000); \"long\"", "long-run")), "long")
        withContext(Dispatchers.Default) { withTimeout(10.seconds) { firstTick.await() } }
        assertTrue(messages.any { (token, message) -> "long-run" in token && tick.matches(message) }, "Expected a progress tick, but got: $messages")

        assertSucceeded(server.client.callTool(runWithToken("\"short\"", "short-run")), "short")
        assertTrue(messages.none { (token, _) -> "short-run" in token }, "A short run should send no progress, but got: $messages")
    }

    companion object {
        private val IDLE_LIMIT = 3.seconds
    }
}
