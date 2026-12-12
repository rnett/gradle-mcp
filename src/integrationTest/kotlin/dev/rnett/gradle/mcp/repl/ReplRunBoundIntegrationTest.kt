package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.DI
import dev.rnett.gradle.mcp.fixtures.gradle.testKotlinProject
import dev.rnett.gradle.mcp.fixtures.mcp.McpServerFixture
import dev.rnett.gradle.mcp.mcp.clientCallBound
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * In a client with a call limit, here Codex with its bound shortened, a `run` whose snippet is still going at the bound stops it and
 * says so; in one without a limit the snippet runs to its end.
 */
class ReplRunBoundIntegrationTest : BaseReplIntegrationTest() {

    /** Codex's 270 seconds are shortened to 15; `opencode` has no limit. Sessions start under `opencode`, so a slow start isn't handed off. */
    private var clientName: String = "codex-mcp-client"

    override fun createFixture(): McpServerFixture = McpServerFixture(
        koinModules = listOf(DI.createModule(createTestConfig())) + createTestModules(),
        callBound = { clientCallBound(clientName, sharedServer = false)?.div(18) }
    )

    @BeforeAll
    fun setupProject() = runBlocking {
        initProject(testKotlinProject { settings("rootProject.name = \"run-bound-test\"") })
        withoutLimit { startRepl() }
    }

    private suspend fun <T> withoutLimit(block: suspend () -> T): T {
        clientName = "opencode"
        try {
            return block()
        } finally {
            clientName = "codex-mcp-client"
        }
    }

    private fun assertStopped(result: CallToolResult) {
        assertTrue(
            result.isError == true && "The snippet was still running after the time this client allows a call, so it was stopped" in result.text,
            "Expected the stopped message, but got: ${result.text}"
        )
    }

    private fun assertWithinBoundAndStop(elapsed: Duration) {
        // The bound, then up to five seconds for the snippet to stop, with room for a slow machine.
        assertTrue(elapsed < BOUND + 10.seconds, "The run should return soon after the bound, but took $elapsed")
    }

    @Test
    fun `a snippet still running at the bound is stopped, keeping what it printed and the session's state`() = runTest(timeout = 5.minutes) {
        runSnippet("val kept = 41")

        val sent = TimeSource.Monotonic.markNow()
        val stopped = callRun("println(\"before the stop\"); Thread.sleep(120_000); \"never\"")
        assertWithinBoundAndStop(sent.elapsedNow())
        assertStopped(stopped)
        assertTrue("before the stop" in stopped.text, stopped.text)

        assertTrue("42" in runSnippet("kept + 1"))
    }

    @Test
    fun `a long run sent straight after a cancelled one still returns within its bound`() = runTest(timeout = 5.minutes) {
        val marker = startMarker()
        // Takes a few seconds to stop, so the cancelled run holds the session's turn while the next run waits for it.
        runAndCancel(
            "${signalStarted(marker)}; try { Thread.sleep(120_000) } catch (e: InterruptedException) { val until = System.currentTimeMillis() + 4_000; while (System.currentTimeMillis() < until) {} }",
            marker
        )

        val sent = TimeSource.Monotonic.markNow()
        val stopped = callRun("Thread.sleep(120_000); \"never\"")
        assertWithinBoundAndStop(sent.elapsedNow())
        assertStopped(stopped)
    }

    @Test
    fun `a snippet that won't stop at the bound ends its session, and the next run says why`() = runTest(timeout = 5.minutes) {
        val id = withoutLimit { startSession() }

        val sent = TimeSource.Monotonic.markNow()
        val ended = callRun("while (true) {}", id)
        assertWithinBoundAndStop(sent.elapsedNow())
        val endedMessage = "The REPL session ended because a snippet still running after the time the client allows a call didn't stop within 5 seconds"
        assertTrue(ended.isError == true && endedMessage in ended.text, "Expected the session-ended message, but got: ${ended.text}")

        val next = callRun("1", id)
        assertTrue(next.isError == true && endedMessage in next.text, "Expected the next run to say why the session ended, but got: ${next.text}")
    }

    @Test
    fun `without a client limit, a snippet longer than the bound runs to its end`() = runTest(timeout = 5.minutes) {
        val result = withoutLimit { callRun("Thread.sleep(${(BOUND + 5.seconds).inWholeMilliseconds}); \"slept\"") }
        assertFalse(result.isError == true, result.text)
        assertTrue("slept" in result.text, result.text)
    }

    companion object {
        private val BOUND = 15.seconds
    }
}
