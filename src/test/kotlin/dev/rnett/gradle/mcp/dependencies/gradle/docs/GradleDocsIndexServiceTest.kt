package dev.rnett.gradle.mcp.dependencies.gradle.docs

import dev.rnett.gradle.mcp.GradleMcpEnvironment
import dev.rnett.gradle.mcp.PRINTLN
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.dependencies.gradle.DefaultDistributionDownloaderService
import dev.rnett.gradle.mcp.lucene.LuceneReaderCache
import dev.rnett.gradle.mcp.tools.PaginationInput
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GradleDocsIndexServiceTest {

    @Test
    fun `search returns matching results from indexed docs`() = runTest {
        val tempDir = Files.createTempDirectory("gradle-mcp-test-index")
        val environment = GradleMcpEnvironment(tempDir)

        val version = "9.4.0"

        val extractor = mockk<ContentExtractorService>()
        every {
            with(any<ProgressReporter>()) {
                extractor.extractEntries(version)
            }
        } returns flow {
            emit("userguide/test.html" to "<html><body><h1>Userguide Test</h1><p>This is some content about dependencies.</p></body></html>".toByteArray())
            emit("dsl/Project.html" to "<html><body><h1>Project DSL</h1><p>Project is the main interface.</p></body></html>".toByteArray())
            emit("release-notes.html" to "<html><body><h1>Release Notes</h1><p>New features in this version.</p></body></html>".toByteArray())
        }

        val markdownService = DefaultMarkdownService()
        val service = DefaultGradleDocsIndexService(extractor, HtmlConverter(markdownService), environment, LuceneReaderCache())

        with(ProgressReporter.PRINTLN) {
            // First run ensureIndexed so it populates the index using the mock flow
            service.ensureIndexed(version)

            // Search for 'dependencies'
            val results = service.search("dependencies", version).results
            assertEquals(1, results.size)
            assertEquals("Userguide Test", results[0].title)
            assertEquals("userguide/test.md", results[0].path)
            assertEquals("userguide", results[0].tag)

            // Search by tag
            val dslResults = service.search("tag:dsl", version).results
            assertEquals(1, dslResults.size)
            assertEquals("Project DSL", dslResults[0].title)

            // Search release notes
            val rnResults = service.search("tag:release-notes", version).results
            assertEquals(1, rnResults.size)
            assertEquals("Release Notes", rnResults[0].title)
        }

        tempDir.toFile().deleteRecursively()
    }

    @Test
    fun `building the index reports the merge after the last page`() = runTest {
        val tempDir = Files.createTempDirectory("gradle-mcp-test-index-progress")
        val environment = GradleMcpEnvironment(tempDir)
        val version = "9.4.0"
        val messages = mutableListOf<String>()
        val progress = ProgressReporter { _, _, message -> synchronized(messages) { messages += message.orEmpty() } }

        val extractor = mockk<ContentExtractorService>()
        every {
            with(any<ProgressReporter>()) { extractor.extractEntries(version) }
        } returns flow {
            progress.report(1.0, 1.0, "[PROCESSING] Extracting documentation")
            emit("userguide/test.html" to "<html><body><h1>Test</h1><p>Content.</p></body></html>".toByteArray())
        }

        val service = DefaultGradleDocsIndexService(extractor, HtmlConverter(DefaultMarkdownService()), environment, LuceneReaderCache())
        with(progress) { service.ensureIndexed(version) }

        assertEquals(listOf("[PROCESSING] Extracting documentation", "[INDEXING] Merging the search index"), messages)
        tempDir.toFile().deleteRecursively()
    }

    @Test
    fun `search pages past twenty hits and says when more follow`() = runTest {
        val tempDir = Files.createTempDirectory("gradle-mcp-test-index-paging")
        val environment = GradleMcpEnvironment(tempDir)
        val version = "9.4.0"

        val extractor = mockk<ContentExtractorService>()
        every {
            with(any<ProgressReporter>()) { extractor.extractEntries(version) }
        } returns flow {
            (1..25).forEach { i ->
                emit("userguide/page$i.html" to "<html><body><h1>Page $i</h1><p>Configuration cache notes.</p></body></html>".toByteArray())
            }
        }

        val service = DefaultGradleDocsIndexService(extractor, HtmlConverter(DefaultMarkdownService()), environment, LuceneReaderCache())

        with(ProgressReporter.PRINTLN) {
            service.ensureIndexed(version)

            val first = service.search("configuration", version)
            assertEquals(20, first.results.size)
            assertTrue(first.hasMore, "More hits follow the first twenty")

            val rest = service.search("configuration", version, PaginationInput(offset = 20, limit = 20))
            assertEquals(5, rest.results.size)
            assertFalse(rest.hasMore, "Nothing follows the last hit")
            assertEquals(
                (1..25).map { "userguide/page$it.md" }.toSet(),
                (first.results + rest.results).map { it.path }.toSet(),
                "The two pages together should hold every hit once"
            )
        }

        tempDir.toFile().deleteRecursively()
    }

    /** A version cached by an older server: its kept archive, a stale converted page and a `.done` marker holding [marker]. */
    private fun cachedVersion(tempDir: Path, version: String, marker: String): Path {
        val versionDir = tempDir.resolve("cache/reading_gradle_docs/$version")
        Files.createDirectories(versionDir.resolve("index"))
        Files.createDirectories(versionDir.resolve("converted/userguide"))
        versionDir.resolve("converted/userguide/page.md").writeText("stale")
        versionDir.resolve("index/.done").writeText(marker)
        ZipOutputStream(Files.newOutputStream(versionDir.resolve("gradle-$version-docs.zip"))).use { zip ->
            zip.putNextEntry(ZipEntry("gradle-$version/docs/userguide/page.html"))
            zip.write("<h1>Fresh Page</h1><h2 id=\"sec:part\"><a class=\"anchor\" href=\"#sec:part\"></a>Part</h2>".toByteArray())
            zip.closeEntry()
        }
        return versionDir
    }

    private fun offlineIndexService(environment: GradleMcpEnvironment): DefaultGradleDocsIndexService {
        val offline = HttpClient(MockEngine { error("No request should be made: ${it.url}") })
        val htmlConverter = HtmlConverter(DefaultMarkdownService())
        val extractor = DefaultContentExtractorService(DefaultDistributionDownloaderService(offline, environment), htmlConverter, environment)
        return DefaultGradleDocsIndexService(extractor, htmlConverter, environment, LuceneReaderCache())
    }

    @ParameterizedTest
    @ValueSource(strings = ["1733000000000", "format=0"])
    fun `a version converted under an older format is converted again from its kept archive`(marker: String) = runTest {
        val tempDir = Files.createTempDirectory("gradle-mcp-test-reconvert")
        try {
            val environment = GradleMcpEnvironment(tempDir)
            val versionDir = cachedVersion(tempDir, "8.10", marker)
            val service = offlineIndexService(environment)

            with(ProgressReporter.PRINTLN) { service.ensureIndexed("8.10") }

            assertEquals("# Fresh Page\n\n## Part {#sec:part}", versionDir.resolve("converted/userguide/page.md").readText().trim().replace("\r\n", "\n"))
            assertEquals(DOCS_FORMAT_VERSION, recordedFormatVersion(versionDir.resolve("index/.done").readText()))
            val results = with(ProgressReporter.PRINTLN) { service.search("fresh", "8.10") }.results
            assertEquals(listOf("userguide/page.md"), results.map { it.path })
            service.close()
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `a version converted under a newer format is read as it is`() = runTest {
        val tempDir = Files.createTempDirectory("gradle-mcp-test-newer-format")
        try {
            val environment = GradleMcpEnvironment(tempDir)
            val marker = "format=${DOCS_FORMAT_VERSION + 1}"
            val versionDir = cachedVersion(tempDir, "8.10", marker)
            val service = offlineIndexService(environment)

            with(ProgressReporter.PRINTLN) { service.ensureIndexed("8.10") }

            assertEquals("stale", versionDir.resolve("converted/userguide/page.md").readText())
            assertEquals(marker, versionDir.resolve("index/.done").readText())
            service.close()
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["userguide/../../../../escape.md", "samples/x/common/../../../../../escape.txt", "<absolute>"])
    fun `an archive entry that escapes the converted-docs folder fails indexing and writes nothing outside it`(entry: String) = runTest {
        val tempDir = Files.createTempDirectory("gradle-mcp-test-escape")
        try {
            val environment = GradleMcpEnvironment(tempDir)
            val version = "9.4.0"
            val path = if (entry == "<absolute>") tempDir.resolve("escape.md").toString() else entry
            val extractor = mockk<ContentExtractorService>()
            every {
                with(any<ProgressReporter>()) { extractor.extractEntries(version) }
            } returns flow {
                emit(path to "escaped".toByteArray())
            }
            val service = DefaultGradleDocsIndexService(extractor, HtmlConverter(DefaultMarkdownService()), environment, LuceneReaderCache())

            assertFailsWith<IllegalArgumentException> {
                with(ProgressReporter.PRINTLN) { service.ensureIndexed(version) }
            }

            val versionDir = environment.cacheDir.resolve("reading_gradle_docs").resolve(version)
            assertFalse(docsDoneMarker(versionDir).exists(), "A failed indexing must not be marked done")
            val convertedDir = versionDir.resolve("converted")
            val written = Files.walk(tempDir).use { files ->
                files.filter { Files.isRegularFile(it) && it.fileName.toString().startsWith("escape") }.toList()
            }
            assertTrue(written.none { !it.startsWith(convertedDir) }, "Written outside the converted docs: $written")
            service.close()
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `verify multi-tagging for best practices`() = runTest {
        val tempDir = Files.createTempDirectory("gradle-mcp-test-multi-tag")
        val environment = GradleMcpEnvironment(tempDir)

        val version = "9.4.0"

        val extractor = mockk<ContentExtractorService>()
        every {
            with(any<ProgressReporter>()) {
                extractor.extractEntries(version)
            }
        } returns flow {
            emit("userguide/best_practices_performance.html" to "<html><body><h1>Performance Best Practices</h1><p>Use build cache.</p></body></html>".toByteArray())
            emit("userguide/intro.html" to "<html><body><h1>Introduction</h1><p>Welcome to Gradle.</p></body></html>".toByteArray())
        }

        val markdownService = DefaultMarkdownService()
        val service = DefaultGradleDocsIndexService(extractor, HtmlConverter(markdownService), environment, LuceneReaderCache())

        with(ProgressReporter.PRINTLN) {
            // Index the mocked files
            service.ensureIndexed(version)

            // Search by 'userguide' tag - should find both
            val userguideResults = service.search("tag:userguide", version).results
            assertEquals(2, userguideResults.size)

            // Search by 'best-practices' tag - should find only one
            val bpResults = service.search("tag:best-practices", version).results
            assertEquals(1, bpResults.size)
            assertEquals("Performance Best Practices", bpResults[0].title)

            // Ensure it's also reachable by keyword
            val cacheResults = service.search("cache", version).results
            assertEquals(1, cacheResults.size)
            assertEquals("Performance Best Practices", cacheResults[0].title)
        }

        tempDir.toFile().deleteRecursively()
    }

    @Test
    fun `verify multi-tagging for upgrading pages`() = runTest {
        val tempDir = Files.createTempDirectory("gradle-mcp-test-upgrading-tag")
        val environment = GradleMcpEnvironment(tempDir)

        val version = "9.4.0"

        val extractor = mockk<ContentExtractorService>()
        every {
            with(any<ProgressReporter>()) {
                extractor.extractEntries(version)
            }
        } returns flow {
            emit("userguide/upgrading_version_9.html" to "<html><body><h1>Upgrading to Gradle 9</h1><p>Map notation is deprecated.</p></body></html>".toByteArray())
            emit("userguide/upgrading_major_version_9.html" to "<html><body><h1>Upgrading Major Version 9</h1><p>Cross-major migration steps.</p></body></html>".toByteArray())
            emit("userguide/configuration_cache.html" to "<html><body><h1>Configuration Cache</h1><p>Enable the configuration cache.</p></body></html>".toByteArray())
            emit("userguide/best_practices_general.html" to "<html><body><h1>General Best Practices</h1><p>Use build cache.</p></body></html>".toByteArray())
            emit("release-notes.html" to "<html><body><h1>Release Notes</h1><p>New features in this version.</p></body></html>".toByteArray())
        }

        val markdownService = DefaultMarkdownService()
        val service = DefaultGradleDocsIndexService(extractor, HtmlConverter(markdownService), environment, LuceneReaderCache())

        with(ProgressReporter.PRINTLN) {
            service.ensureIndexed(version)

            // Upgrading pages should be tagged with both 'userguide' and 'upgrading'
            val upgradingResults = service.search("tag:upgrading", version).results
            assertEquals(2, upgradingResults.size)
            val upgradingTitles = upgradingResults.map { it.title }.toSet()
            assertEquals(setOf("Upgrading to Gradle 9", "Upgrading Major Version 9"), upgradingTitles)

            // Non-upgrading userguide pages should NOT have the upgrading tag
            val upgradingPaths = upgradingResults.map { it.path }.toSet()
            assert("userguide/configuration_cache.md" !in upgradingPaths) { "configuration_cache should not be tagged as upgrading" }
            assert("userguide/best_practices_general.md" !in upgradingPaths) { "best_practices_general should not be tagged as upgrading" }

            // Best practices should still work and NOT have upgrading tag
            val bpResults = service.search("tag:best-practices", version).results
            assertEquals(1, bpResults.size)
            assertEquals("General Best Practices", bpResults[0].title)

            // Release notes should NOT have upgrading tag
            val rnResults = service.search("tag:release-notes", version).results
            assertEquals(1, rnResults.size)
            assertEquals("Release Notes", rnResults[0].title)

            // All userguide pages (including upgrading) should be findable via tag:userguide
            val userguideResults = service.search("tag:userguide", version).results
            assertEquals(4, userguideResults.size)
        }

        tempDir.toFile().deleteRecursively()
    }
}
