package dev.rnett.gradle.mcp.utils

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.createDirectories
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

object FileLockManager {
    val LOGGER = LoggerFactory.getLogger(FileLockManager::class.java)

    /**
     * Executes the [action] with a file lock on the specified [lockFile].
     * Retries acquisition until [timeout] is reached.
     * If [shared] is true, multiple readers can hold the lock simultaneously.
     */
    suspend inline fun <T> withLock(
        lockFile: Path,
        timeout: Duration = 60.seconds,
        shared: Boolean = false,
        timeSource: TimeSource = TimeSource.Monotonic,
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
        crossinline action: suspend () -> T
    ): T {
        val absolutePath = lockFile.toAbsolutePath()

        val start = timeSource.markNow()
        var lastLog = timeSource.markNow()
        val originalContext = currentCoroutineContext()

        return withContext(dispatcher) {
            var channel: FileChannel? = null
            var lock: FileLock? = null
            try {
                while (lock == null) {
                    try {
                        // Null while another caller in this JVM has the file open. Intra-JVM re-entrancy is
                        // NOT supported: a coroutine that already holds a lock on this file waits here until timeout.
                        if (channel == null) channel = openChannel(absolutePath)
                        lock = channel?.tryLock(0L, Long.MAX_VALUE, shared)
                    } catch (e: OverlappingFileLockException) {
                        // Locked through a channel this manager didn't open; retry.
                    } catch (e: IOException) {
                        // On Windows, this can happen if the file is being deleted or other transient issues
                        val msg = e.message?.lowercase() ?: ""
                        if (!msg.contains("access is denied") && !msg.contains("no such file")) {
                            throw e
                        }
                        // Close channel on IO exception so we retry opening it
                        channel?.let { closeChannel(absolutePath, it) }
                        channel = null
                    }

                    if (lock == null) {
                        if (start.elapsedNow() > timeout) {
                            throw IOException("Failed to acquire ${if (shared) "shared" else "exclusive"} lock on $absolutePath after ${timeout.inWholeSeconds}s")
                        }

                        if (lastLog.elapsedNow() > 5.seconds) {
                            LOGGER.info("Still waiting for ${if (shared) "shared" else "exclusive"} lock on $absolutePath... (${start.elapsedNow().inWholeSeconds}s elapsed)")
                            lastLog = timeSource.markNow()
                        }

                        delay(500)
                    }
                }

                LOGGER.debug("Acquired {} lock on {}", if (shared) "shared" else "exclusive", absolutePath)
                return@withContext withContext(originalContext) { action() }
            } finally {
                lock?.release()
                channel?.let { closeChannel(absolutePath, it) }
                LOGGER.debug("Released {} lock on {}", if (shared) "shared" else "exclusive", absolutePath)
            }
        }
    }

    /**
     * Attempts to acquire a non-blocking advisory lock on [lockFile].
     * Returns an [AdvisoryLock] if successful, or null if denied.
     * The lock is released when [AdvisoryLock.close] is called.
     */
    fun tryLockAdvisory(lockFile: Path, shared: Boolean = false): AdvisoryLock? {
        val absolutePath = lockFile.toAbsolutePath()
        val channel = try {
            openChannel(absolutePath)
        } catch (e: Exception) {
            null
        } ?: return null

        val lock = try {
            channel.tryLock(0L, Long.MAX_VALUE, shared)
        } catch (e: Exception) {
            null
        }

        return if (lock != null) {
            AdvisoryLock(absolutePath, channel, lock)
        } else {
            closeChannel(absolutePath, channel)
            null
        }
    }

    /**
     * Files this JVM has a lock channel open on. On Linux and macOS closing any channel on a file releases every lock
     * the process holds on it, so a second channel must never be opened while one is in use, even just to probe.
     */
    private val openFiles: MutableSet<Path> = ConcurrentHashMap.newKeySet()

    /**
     * Opens a lock channel on [absolutePath], or returns null while another caller in this JVM has one open.
     * The channel must be closed with [closeChannel].
     */
    @PublishedApi
    internal fun openChannel(absolutePath: Path): FileChannel? {
        val key = absolutePath.normalize()
        if (!openFiles.add(key)) return null
        try {
            absolutePath.parent.createDirectories()
            return FileChannel.open(
                absolutePath,
                StandardOpenOption.CREATE,
                StandardOpenOption.READ,
                StandardOpenOption.WRITE
            )
        } catch (e: Throwable) {
            openFiles.remove(key)
            throw e
        }
    }

    @PublishedApi
    internal fun closeChannel(absolutePath: Path, channel: FileChannel) {
        try {
            channel.close()
        } finally {
            openFiles.remove(absolutePath.normalize())
        }
    }
}

/**
 * A wrapper for a [FileLock] and its associated [FileChannel] that implements [AutoCloseable].
 */
class AdvisoryLock(private val path: Path, private val channel: FileChannel, private val lock: FileLock) : AutoCloseable {
    override fun close() {
        try {
            lock.release()
        } catch (e: Exception) {
            // Ignored on close
        } finally {
            FileLockManager.closeChannel(path, channel)
        }
    }
}


