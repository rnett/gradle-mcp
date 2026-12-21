package dev.rnett.gradle.mcp.gradle

import io.mockk.mockk
import org.gradle.tooling.GradleConnector
import org.gradle.tooling.ProjectConnection
import org.junit.jupiter.api.Test
import java.io.File
import java.net.URI
import java.nio.file.Paths
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GradleConnectionServiceTest {

    private class RecordingConnector(
        private val shouldThrowOnDisconnect: Boolean = false
    ) : GradleConnector() {
        var disconnectCalled = false

        override fun useInstallation(gradleInstallation: File): GradleConnector = this
        override fun useGradleVersion(gradleVersion: String): GradleConnector = this
        override fun useDistribution(gradleDistribution: URI): GradleConnector = this
        override fun useBuildDistribution(): GradleConnector = this
        override fun forProjectDirectory(projectDir: File): GradleConnector = this
        override fun useGradleUserHomeDir(gradleUserHomeDir: File): GradleConnector = this
        override fun connect(): ProjectConnection = throw UnsupportedOperationException("not needed in unit test")
        override fun disconnect() {
            disconnectCalled = true
            if (shouldThrowOnDisconnect) throw RuntimeException("disconnect failure")
        }
    }

    /** Holds its first use open until [releaseFirst], and records whether another use began meanwhile. */
    private class OverlapProbeConnector : GradleConnector() {
        val firstEntered = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val uses = AtomicInteger()
        private val inUse = AtomicInteger()
        private val connection = mockk<ProjectConnection>()

        @Volatile
        var overlapped = false
            private set

        private fun <T> record(body: () -> T): T {
            if (inUse.incrementAndGet() > 1) overlapped = true
            try {
                if (uses.incrementAndGet() == 1) {
                    firstEntered.countDown()
                    releaseFirst.await(10, TimeUnit.SECONDS)
                }
                return body()
            } finally {
                inUse.decrementAndGet()
            }
        }

        override fun useInstallation(gradleInstallation: File): GradleConnector = this
        override fun useGradleVersion(gradleVersion: String): GradleConnector = this
        override fun useDistribution(gradleDistribution: URI): GradleConnector = this
        override fun useBuildDistribution(): GradleConnector = this
        override fun forProjectDirectory(projectDir: File): GradleConnector = this
        override fun useGradleUserHomeDir(gradleUserHomeDir: File): GradleConnector = this
        override fun connect(): ProjectConnection = record { connection }
        override fun disconnect() = record { }
    }

    /**
     * Runs [first] until it is inside the probe, then [second], and fails if [second] used the probe before [first] left it.
     * [first] is released once [second] is seen waiting, or has already used the probe.
     */
    private fun assertTakesTurns(probe: OverlapProbeConnector, first: () -> Unit, second: () -> Unit) {
        val firstCall = FutureTask<Unit> { first() }
        val secondCall = FutureTask<Unit> { second() }
        try {
            thread { firstCall.run() }
            assertTrue(probe.firstEntered.await(10, TimeUnit.SECONDS), "the first call never reached the connector")
            val secondThread = thread { secondCall.run() }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (!probe.overlapped && secondThread.state != Thread.State.BLOCKED && secondThread.state != Thread.State.WAITING) {
                check(System.nanoTime() < deadline) { "the second call neither used the connector nor waited for it" }
                Thread.onSpinWait()
            }
        } finally {
            probe.releaseFirst.countDown()
        }
        firstCall.get(10, TimeUnit.SECONDS)
        secondCall.get(10, TimeUnit.SECONDS)
        assertFalse(probe.overlapped, "the second call used the connector while the first was still using it")
    }

    @Test
    fun `concurrent connects on one root take turns on its connector`() {
        val service = DefaultGradleConnectionService()
        val probe = OverlapProbeConnector()
        val root = Paths.get("/tmp/projectA")
        service.connectors[root] = probe

        assertTakesTurns(probe, first = { service.connect(root) }, second = { service.connect(root) })

        assertEquals(2, probe.uses.get())
    }

    @Test
    fun `close waits for a connect in progress on the same connector`() {
        val service = DefaultGradleConnectionService()
        val probe = OverlapProbeConnector()
        val root = Paths.get("/tmp/projectA")
        service.connectors[root] = probe

        assertTakesTurns(probe, first = { service.connect(root) }, second = { service.close() })

        assertEquals(2, probe.uses.get())
        assertTrue(service.connectors.isEmpty())
    }

    @Test
    @Suppress("SENSELESS_COMPARISON", "USELESS_IS_CHECK")
    fun `GradleConnectionService extends AutoCloseable`() {
        val service: GradleConnectionService = DefaultGradleConnectionService()
        assertTrue(service is AutoCloseable)
        service.close()
    }

    @Test
    fun `close calls disconnect on all managed connectors`() {
        val service = DefaultGradleConnectionService()
        val c1 = RecordingConnector()
        val c2 = RecordingConnector()
        val c3 = RecordingConnector()

        service.connectors[Paths.get("/tmp/projectA")] = c1
        service.connectors[Paths.get("/tmp/projectB")] = c2
        service.connectors[Paths.get("/tmp/projectC")] = c3

        service.close()

        assertTrue(c1.disconnectCalled, "c1 disconnect should be called")
        assertTrue(c2.disconnectCalled, "c2 disconnect should be called")
        assertTrue(c3.disconnectCalled, "c3 disconnect should be called")
        assertTrue(service.connectors.isEmpty(), "connectors map should be cleared after close")
    }

    @Test
    fun `close handles disconnect exceptions and still clears map`() {
        val service = DefaultGradleConnectionService()
        val c1 = RecordingConnector(shouldThrowOnDisconnect = true)
        val c2 = RecordingConnector()
        val c3 = RecordingConnector(shouldThrowOnDisconnect = true)

        service.connectors[Paths.get("/tmp/p1")] = c1
        service.connectors[Paths.get("/tmp/p2")] = c2
        service.connectors[Paths.get("/tmp/p3")] = c3

        // should not throw despite failures
        service.close()

        assertTrue(c1.disconnectCalled)
        assertTrue(c2.disconnectCalled)
        assertTrue(c3.disconnectCalled)
        assertTrue(service.connectors.isEmpty())
    }

    @Test
    fun `close is safe when no connectors`() {
        val service = DefaultGradleConnectionService()
        // should not throw
        service.close()
        assertTrue(service.connectors.isEmpty())
    }

    @Test
    fun `close can be called multiple times safely`() {
        val service = DefaultGradleConnectionService()
        val c1 = RecordingConnector()
        service.connectors[Paths.get("/tmp/projectA")] = c1

        service.close()
        assertTrue(c1.disconnectCalled)
        assertTrue(service.connectors.isEmpty())

        // second close should be no-op and not throw
        service.close()
        assertTrue(service.connectors.isEmpty())
    }
}
