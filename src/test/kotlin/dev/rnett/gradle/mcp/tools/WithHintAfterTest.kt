package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.ProgressReporter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class WithHintAfterTest {
    private val reports = mutableListOf<Report>()
    private val recorder = ProgressReporter { progress, total, message -> reports += Report(progress, total, message) }

    @Test
    fun `work that ends before the delay never shows the hint`() = runTest {
        val result = recorder.withHintAfter(10.seconds, "HINT") { reporter ->
            reporter.report(0.5, 1.0, "working")
            delay(9.seconds)
            "done"
        }
        advanceTimeBy(5.seconds)
        runCurrent()

        assertEquals("done", result)
        assertEquals(listOf(Report(0.5, 1.0, "working")), reports)
    }

    @Test
    fun `the hint is reported at the delay with the last progress and added to later messages`() = runTest {
        val finish = CompletableDeferred<Unit>()
        val call = async {
            recorder.withHintAfter(10.seconds, "HINT") { reporter ->
                reporter.report(0.5, 1.0, "working")
                finish.await()
                reporter.report(0.75, 1.0, "still working")
            }
        }
        advanceTimeBy(10.seconds)
        runCurrent()
        assertEquals(listOf(Report(0.5, 1.0, "working"), Report(Math.nextUp(0.5), 1.0, "working — HINT")), reports)

        finish.complete(Unit)
        call.await()
        assertEquals(Report(0.75, 1.0, "still working — HINT"), reports.last())
    }
}

private data class Report(val progress: Double, val total: Double?, val message: String?)
