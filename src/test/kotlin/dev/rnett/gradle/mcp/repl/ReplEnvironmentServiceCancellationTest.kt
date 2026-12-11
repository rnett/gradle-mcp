package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.gradle.GradleProjectRoot
import dev.rnett.gradle.mcp.gradle.GradleProvider
import dev.rnett.gradle.mcp.gradle.build.RunningBuild
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class ReplEnvironmentServiceCancellationTest {

    @Test
    fun `cancelling a REPL start stops its environment build`() = runTest {
        val waiting = CompletableDeferred<Unit>()
        val running = mockk<RunningBuild>(relaxed = true)
        coEvery { running.awaitFinished() } coAnswers {
            waiting.complete(Unit)
            awaitCancellation()
        }
        val gradle = mockk<GradleProvider>(relaxed = true)
        every { gradle.runBuild(any(), any(), any(), any(), any(), any()) } returns running
        val service = DefaultReplEnvironmentService(gradle)

        val call = launch {
            with(ProgressReporter.NONE) {
                service.resolveReplEnvironment(GradleProjectRoot("."), ":", "main", emptyList(), handOffAfter = null)
            }
        }
        waiting.await()
        call.cancelAndJoin()

        verify(exactly = 1) { running.stop() }
    }
}
