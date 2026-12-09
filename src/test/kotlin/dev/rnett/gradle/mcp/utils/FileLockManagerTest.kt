package dev.rnett.gradle.mcp.utils

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.TimeUnit
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

@OptIn(ExperimentalPathApi::class)
class FileLockManagerTest {

    private lateinit var tempDir: Path

    @BeforeEach
    fun setup() {
        tempDir = createTempDirectory("file-lock-manager-test")
    }

    @AfterEach
    fun cleanup() {
        tempDir.deleteRecursively()
    }

    private class TestTimeSource(private val scheduler: TestCoroutineScheduler) : TimeSource {
        override fun markNow(): TimeMark = object : TimeMark {
            val start = scheduler.currentTime
            override fun elapsedNow(): Duration = (scheduler.currentTime - start).milliseconds
        }
    }

    @Test
    fun `withLock acquires lock and executes action`() = runTest {
        val lockFile = tempDir.resolve("test.lock")
        var executed = false
        FileLockManager.withLock(lockFile, timeSource = TestTimeSource(testScheduler), dispatcher = StandardTestDispatcher(testScheduler)) {
            executed = true
        }
        assertEquals(true, executed)
    }

    @Test
    fun `withLock prevents concurrent access`() = runTest {
        val lockFile = tempDir.resolve("concurrent.lock")
        var counter = 0
        val timeSource = TestTimeSource(testScheduler)
        val dispatcher = StandardTestDispatcher(testScheduler)

        val jobs = List(5) {
            async(dispatcher) {
                FileLockManager.withLock(lockFile, timeSource = timeSource, dispatcher = dispatcher) {
                    val current = counter
                    delay(50)
                    counter = current + 1
                }
            }
        }

        jobs.awaitAll()
        assertEquals(5, counter)
    }

    @Test
    fun `withLock fails on lock upgrade`() = runTest {
        val lockFile = tempDir.resolve("upgrade.lock")
        val timeSource = TestTimeSource(testScheduler)
        val dispatcher = StandardTestDispatcher(testScheduler)

        FileLockManager.withLock(lockFile, shared = true, timeSource = timeSource, dispatcher = dispatcher) {
            // Attempting to upgrade to exclusive should fail
            assertFailsWith<IOException> {
                FileLockManager.withLock(lockFile, timeout = 100.milliseconds, shared = false, timeSource = timeSource, dispatcher = dispatcher) {
                    // Should not reach here
                }
            }
        }
    }

    @Test
    fun `a probe in this JVM does not free the holder's lock`() = runTest {
        val lockFile = tempDir.resolve("probe.lock")
        val timeSource = TestTimeSource(testScheduler)
        val dispatcher = StandardTestDispatcher(testScheduler)

        FileLockManager.withLock(lockFile, timeSource = timeSource, dispatcher = dispatcher) {
            assertNull(FileLockManager.tryLockAdvisory(lockFile, shared = true), "probe should be denied while the lock is held")
            assertFailsWith<IOException> {
                FileLockManager.withLock(lockFile, timeout = 100.milliseconds, shared = true, timeSource = timeSource, dispatcher = dispatcher) {}
            }
            // On Linux and macOS, closing a second channel on the file would have released the lock for the whole process.
            assertTrue(isLockedByAnotherProcess(lockFile), "lock should still be held after the probes")
        }
    }

    private fun isLockedByAnotherProcess(lockFile: Path): Boolean {
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val process = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), LockProbe::class.java.name, lockFile.toString())
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText().trim()
        assertTrue(process.waitFor(30, TimeUnit.SECONDS), "lock probe process timed out")
        return when (output) {
            "locked" -> true
            "free" -> false
            else -> fail("Unexpected lock probe output: $output")
        }
    }
}

object LockProbe {
    @JvmStatic
    fun main(args: Array<String>) {
        FileChannel.open(Path.of(args[0]), StandardOpenOption.READ, StandardOpenOption.WRITE).use { channel ->
            val lock = try {
                channel.tryLock(0L, Long.MAX_VALUE, true)
            } catch (_: IOException) {
                null
            }
            println(if (lock == null) "locked" else "free")
        }
    }
}
