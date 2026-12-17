package dev.rnett.gradle.mcp.dependencies.gradle.docs

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.channels.FileChannel
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.createParentDirectories
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.setLastModifiedTime
import kotlin.io.path.writeText
import kotlin.test.assertEquals

class UnusedDocsVersionsTest {

    @TempDir
    lateinit var docsDir: Path

    private val now: Instant = Instant.now()

    private suspend fun sweep(versionMutex: (String) -> Mutex = { Mutex() }) = removeUnusedDocsVersions(docsDir, now, versionMutex)

    /** A version as a preparation leaves it: lock, archive, pages and index, with `.done` last touched [lastUsedDaysAgo] days ago. */
    private fun preparedVersion(version: String, lastUsedDaysAgo: Long): Path {
        val versionDir = docsDir.resolve(version)
        versionDir.resolve(".lock").createParentDirectories().createFile()
        versionDir.resolve("gradle-$version-docs.zip").writeText("zip")
        versionDir.resolve("converted/userguide/page.md").createParentDirectories().writeText("# Page")
        versionDir.resolve("index/segments_1").createParentDirectories().writeText("index")
        docsDoneMarker(versionDir).apply {
            writeText("format=$DOCS_FORMAT_VERSION")
            setLastModifiedTime(FileTime.from(now.minus(Duration.ofDays(lastUsedDaysAgo))))
        }
        return versionDir
    }

    private fun Path.entryNames(): Set<String> = listDirectoryEntries().map { it.name }.toSet()

    @Test
    fun `a version unused for 40 days is removed down to its lock, and one used yesterday stays`() = runTest {
        val old = preparedVersion("8.0", lastUsedDaysAgo = 40)
        val recent = preparedVersion("9.0.0", lastUsedDaysAgo = 1)

        sweep()

        assertEquals(setOf(".lock"), old.entryNames())
        assertEquals(setOf(".lock", "gradle-9.0.0-docs.zip", "converted", "index"), recent.entryNames())
        assertEquals(setOf("segments_1", ".done"), recent.resolve("index").entryNames())
    }

    @Test
    fun `a failed fetch's leftovers are removed at once, and a folder holding only its lock is left alone`() = runTest {
        val failed = docsDir.resolve("9.2")
        failed.resolve("index").createDirectories()
        failed.resolve("converted").createDirectories()
        val lockOnly = docsDir.resolve("9.1.0")
        lockOnly.resolve(".lock").createParentDirectories().createFile()

        sweep()

        assertEquals(setOf(".lock"), failed.entryNames())
        assertEquals(setOf(".lock"), lockOnly.entryNames())
    }

    @Test
    fun `a version whose lock another holder has is skipped`() = runTest {
        val old = preparedVersion("8.0", lastUsedDaysAgo = 40)
        val before = old.entryNames()

        // Stands in for another server process preparing the version.
        FileChannel.open(old.resolve(".lock"), StandardOpenOption.WRITE).use { channel ->
            channel.lock().use { sweep() }
        }

        assertEquals(before, old.entryNames())
    }

    @Test
    fun `a version whose in-process mutex is held is skipped`() = runTest {
        val old = preparedVersion("8.0", lastUsedDaysAgo = 40)
        val before = old.entryNames()
        val held = Mutex(locked = true)

        sweep { version -> if (version == "8.0") held else Mutex() }

        assertEquals(before, old.entryNames())
        assertEquals(true, held.isLocked, "The sweep should leave a mutex it didn't take locked")
    }
}
