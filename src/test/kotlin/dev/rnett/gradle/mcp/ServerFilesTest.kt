package dev.rnett.gradle.mcp

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.setLastModifiedTime
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ServerFilesTest {

    @TempDir
    lateinit var tempDir: Path

    private val now = Instant.now()

    private fun file(name: String, age: Duration): Path = tempDir.resolve(name).apply {
        writeText(name)
        setLastModifiedTime(FileTime.from(now.minus(age)))
    }

    @Test
    fun `removes files unused for a month and keeps the rest`() {
        val old = file("old.jar", Duration.ofDays(40))
        val oldTemp = file("old.jar.tmp.0b5b1e4c-7c1d-4c55-9a4c-2f1f8a0f3f3a", Duration.ofDays(40))
        val recent = file("recent.jar", Duration.ofDays(1))
        val folder = tempDir.resolve("folder").createDirectories()
        folder.resolve("inner.jar").writeText("inner")
        folder.setLastModifiedTime(FileTime.from(now.minus(Duration.ofDays(40))))

        removeUnusedFiles(tempDir, now)

        assertFalse(old.exists())
        assertFalse(oldTemp.exists())
        assertTrue(recent.exists())
        assertTrue(folder.resolve("inner.jar").exists())
    }

    @Test
    fun `lock files stay however old`() {
        val lock = file("x.lock", Duration.ofDays(40))
        val library = file("libkotlin.so", Duration.ofDays(40))

        removeUnusedFiles(tempDir, now)

        assertTrue(lock.exists())
        assertFalse(library.exists())
    }

    @Test
    fun `a missing folder is skipped`() {
        removeUnusedFiles(tempDir.resolve("missing"), now)
    }

    @Test
    fun `the startup sweep covers the working directory's folders and the old home's`() {
        val home = tempDir.resolve("home")
        val environment = GradleMcpEnvironment(tempDir.resolve("working"))
        val oldDir = home.resolve(".gradle-mcp")

        val folders = serverFileFolders(home, environment)

        assertEquals(
            listOf(
                environment.jarsDir,
                environment.initScriptsDir,
                oldDir.resolve("jars"),
                oldDir.resolve("init-scripts"),
                oldDir.resolve("logs"),
            ),
            folders
        )
    }

    @Test
    fun `the startup sweep covers each version of the old parser cache`() {
        val home = tempDir.resolve("home")
        val environment = GradleMcpEnvironment(tempDir.resolve("working"))
        val oldCache = home.resolve(".gradle-mcp/cache")
        val version = oldCache.resolve("tree-sitter-language-pack/v1.0.0")
        version.resolve("libs").createDirectories()
        oldCache.resolve("cas").createDirectories()

        val folders = serverFileFolders(home, environment)

        assertTrue(version in folders)
        assertTrue(version.resolve("libs") in folders)
        assertEquals(listOf(version, version.resolve("libs")), folders.filter { it.startsWith(oldCache) })
    }

    @Test
    fun `the startup sweep removes old files from every folder`() {
        val home = tempDir.resolve("home")
        val environment = GradleMcpEnvironment(tempDir.resolve("working"))
        val oldFiles = serverFileFolders(home, environment).map { folder ->
            folder.createDirectories().resolve("old").apply {
                writeText("old")
                setLastModifiedTime(FileTime.from(now.minus(Duration.ofDays(40))))
            }
        }

        removeUnusedServerFiles(home, environment)

        assertTrue(oldFiles.none { it.exists() })
    }
}
