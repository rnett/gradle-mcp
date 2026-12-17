package dev.rnett.gradle.mcp.dependencies.gradle.docs

import dev.rnett.gradle.mcp.runCatchingExceptCancellation
import dev.rnett.gradle.mcp.utils.FileLockManager
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import org.slf4j.LoggerFactory
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteIfExists
import kotlin.io.path.deleteRecursively
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.notExists

private val LOGGER = LoggerFactory.getLogger("dev.rnett.gradle.mcp.dependencies.gradle.docs.UnusedDocsVersions")

/** How long a version's docs may go unused before a sweep removes them. */
private val UNUSED_DOCS_AGE: Duration = Duration.ofDays(30)

/**
 * Removes the docs of each version folder in [docsDir] that no call has used for [UNUSED_DOCS_AGE] before [now], and the
 * leftovers of a failed or interrupted preparation, skipping a version whose [versionMutex] or lock file is held. Each folder
 * and its lock file stay. Throws only when cancelled.
 */
internal suspend fun removeUnusedDocsVersions(docsDir: Path, now: Instant, versionMutex: (version: String) -> Mutex) {
    val cutoff = now.minus(UNUSED_DOCS_AGE)
    val versionDirs = try {
        if (docsDir.notExists()) return
        docsDir.listDirectoryEntries().filter { it.isDirectory(LinkOption.NOFOLLOW_LINKS) }
    } catch (e: Exception) {
        LOGGER.warn("Could not list the Gradle docs versions in {}", docsDir, e)
        return
    }
    versionDirs.forEach { versionDir ->
        runCatchingExceptCancellation { removeIfUnused(versionDir, cutoff, versionMutex) }
            .onFailure { LOGGER.warn("Could not clean up the Gradle docs in {}", versionDir, it) }
    }
}

/** Without a `.done` marker, anything but the lock file is what a preparation left when it failed or was cut short. */
private fun isRemovable(versionDir: Path, cutoff: Instant): Boolean {
    val lastUsed = try {
        docsDoneMarker(versionDir).getLastModifiedTime().toInstant()
    } catch (_: NoSuchFileException) {
        val lockFile = docsLockFile(versionDir)
        return versionDir.listDirectoryEntries().any { it != lockFile }
    }
    return !lastUsed.isAfter(cutoff)
}

@OptIn(ExperimentalPathApi::class)
private suspend fun removeIfUnused(versionDir: Path, cutoff: Instant, versionMutex: (version: String) -> Mutex) {
    currentCoroutineContext().ensureActive()
    if (!isRemovable(versionDir, cutoff)) return
    val mutex = versionMutex(versionDir.name)
    if (!mutex.tryLock()) return
    try {
        val lockFile = docsLockFile(versionDir)
        FileLockManager.tryLockAdvisory(lockFile)?.use {
            // A call may have used the version between the first look and taking the locks.
            if (!isRemovable(versionDir, cutoff)) return
            // The marker goes first, so a sweep stopped partway leaves a version that is prepared again rather than read half-deleted.
            docsDoneMarker(versionDir).deleteIfExists()
            var removedAll = true
            versionDir.listDirectoryEntries().filter { it != lockFile }.forEach { entry ->
                currentCoroutineContext().ensureActive()
                // On Windows an index file a server process still has mapped won't delete; the next sweep retries it.
                runCatchingExceptCancellation { entry.deleteRecursively() }.onFailure {
                    removedAll = false
                    LOGGER.warn("Could not remove all of {}", entry, it)
                }
            }
            if (removedAll) LOGGER.info("Removed the unused Gradle docs in {}", versionDir)
        }
    } finally {
        mutex.unlock()
    }
}
