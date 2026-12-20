package dev.rnett.gradle.mcp.dependencies

import dev.rnett.gradle.mcp.GradleMcpEnvironment
import dev.rnett.gradle.mcp.dependencies.model.CASDependencySourcesDir
import dev.rnett.gradle.mcp.dependencies.model.GradleDependency
import dev.rnett.gradle.mcp.dependencies.model.SessionViewSourcesDir
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createFile
import kotlin.io.path.createParentDirectories
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.setLastModifiedTime
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days

@OptIn(ExperimentalPathApi::class)
class SourceStorageServiceTest {

    @TempDir
    lateinit var tempDir: Path

    private val environment by lazy { GradleMcpEnvironment(tempDir.resolve("mcp")) }

    private val dependency by lazy {
        GradleDependency(id = "org.example:lib:1.0", group = "org.example", name = "lib", version = "1.0", sourcesFile = tempDir.resolve("lib-sources.jar"))
    }

    private fun completedCasEntry(storage: SourceStorageService): CASDependencySourcesDir {
        val cas = storage.getCASDependencySourcesDir("ab" + "0".repeat(30))
        cas.sources.resolve("org/example/Lib.kt").createParentDirectories().writeText("class Lib")
        cas.normalizedDir.resolve("org/example/Lib.kt").createParentDirectories().writeText("class Lib")
        cas.baseCompletedMarker.createFile()
        return cas
    }

    /** A view of [cas] last modified two days ago, so a prune with a one-day limit removes it. */
    private suspend fun agedView(storage: SourceStorageService, cas: CASDependencySourcesDir): SessionViewSourcesDir {
        val view = storage.createSessionView(mapOf(dependency to cas))
        // The prefix is nested, so the link sits under a real directory as it does for every real dependency.
        val link = view.sources.resolve(requireNotNull(dependency.relativePrefix))
        val attributes = Files.readAttributes(link, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        // A copied view has nothing to follow, so the prune tests would pass against any delete.
        assertTrue(attributes.isSymbolicLink || attributes.isOther, "Expected $link to be a junction or symbolic link")
        view.baseDir.setLastModifiedTime(FileTime.from(Instant.now().minus(2, ChronoUnit.DAYS)))
        return view
    }

    @Test
    @Tag("os")
    fun `pruning an old view removes its links and leaves the cached files they point to`() = runTest {
        val storage = DefaultSourceStorageService(environment)
        val cas = completedCasEntry(storage)
        val view = agedView(storage, cas)

        storage.pruneSessionViews(1.days)

        assertFalse(view.baseDir.exists(), "The old view must be pruned")
        assertEquals("class Lib", cas.normalizedDir.resolve("org/example/Lib.kt").readText())
        assertEquals("class Lib", cas.sources.resolve("org/example/Lib.kt").readText())
        assertTrue(cas.baseCompletedMarker.exists())
    }

    @Test
    @Tag("os")
    fun `pruning an old view removes a link whose cached target is gone`() = runTest {
        val storage = DefaultSourceStorageService(environment)
        val cas = completedCasEntry(storage)
        val view = agedView(storage, cas)
        cas.baseDir.deleteRecursively()

        storage.pruneSessionViews(1.days)

        assertFalse(view.baseDir.exists(), "The old view must be pruned even though its link dangles")
    }

    @Test
    fun `construction removes the previous cache version and resolves entries under the current one`() {
        environment.cacheDir.resolve("cas/v3/ab/abc/sources/Lib.kt").createParentDirectories().writeText("class Lib")

        val storage = DefaultSourceStorageService(environment)

        assertFalse(environment.cacheDir.resolve("cas/v3").exists(), "Entries from before v4 may have been emptied by pruning and must be rebuilt")
        assertEquals(environment.cacheDir.resolve("cas/v4/ab/abc"), storage.getCASDependencySourcesDir("abc").baseDir)
    }
}
