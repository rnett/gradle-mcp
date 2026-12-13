package dev.rnett.gradle.mcp.dependencies.gradle.docs

import dev.rnett.gradle.mcp.DocsKind
import dev.rnett.gradle.mcp.GradleMcpEnvironment
import dev.rnett.gradle.mcp.PRINTLN
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.dependencies.gradle.DistributionDownloaderService
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ContentExtractorServiceTest {

    @Test
    fun `ensureProcessed extracts and converts docs with nested root`() = runTest {
        val tempDir = Files.createTempDirectory("gradle-mcp-test-extract-nested")
        try {
            val environment = GradleMcpEnvironment(tempDir)

            val zipPath = tempDir.resolve("test-docs-nested.zip")
            val baos = ByteArrayOutputStream()
            ZipOutputStream(baos).use { zos ->
                // Nested root: gradle-9.4.0/docs/...
                zos.putNextEntry(ZipEntry("gradle-9.4.0/docs/userguide/index.html"))
                zos.write("<h1>Userguide</h1>".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("gradle-9.4.0/docs/release-notes.html"))
                zos.write("<h1>Release Notes</h1>".toByteArray())
                zos.closeEntry()
            }
            Files.write(zipPath, baos.toByteArray())

            val downloader = mockk<DistributionDownloaderService>()
            coEvery {
                with(any<ProgressReporter>()) {
                    downloader.downloadDocs("9.4.0")
                }
            } returns zipPath

            val markdownService = DefaultMarkdownService()
            val htmlConverter = HtmlConverter(markdownService)
            val service = DefaultContentExtractorService(downloader, htmlConverter, environment)

            val convertedDir = tempDir.resolve("cache/reading_gradle_docs/9.4.0/converted")
            with(ProgressReporter.PRINTLN) {
                service.extractEntries("9.4.0").collect { (path, bytes) ->
                    val isHtml = path.endsWith(".html")
                    val targetPath = if (isHtml) path.replace(".html", ".md") else path
                    val processedBytes = if (isHtml) htmlConverter.convert(String(bytes), DocsKind.USERGUIDE).toByteArray() else bytes
                    val outFile = convertedDir.resolve(targetPath)
                    Files.createDirectories(outFile.parent)
                    outFile.writeText(String(processedBytes))
                }
            }
            assertTrue(convertedDir.resolve("userguide/index.md").exists(), "userguide/index.md should exist")
            assertEquals("# Userguide", convertedDir.resolve("userguide/index.md").readText().trim())
            assertTrue(convertedDir.resolve("release-notes.md").exists(), "release-notes.md should exist")
            assertEquals("# Release Notes", convertedDir.resolve("release-notes.md").readText().trim())

        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `Gradle's own Markdown beside an HTML page is skipped`() = runTest {
        val tempDir = Files.createTempDirectory("gradle-mcp-test-extract-md-sibling")
        try {
            val zipPath = tempDir.resolve("test-docs-md.zip")
            ZipOutputStream(Files.newOutputStream(zipPath)).use { zos ->
                // Gradle's Markdown both before and after its HTML sibling, as archive order isn't guaranteed.
                zos.putNextEntry(ZipEntry("gradle-9.9.4/docs/userguide/x.md"))
                zos.write("# Gradle's Markdown".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("gradle-9.9.4/docs/userguide/x.html"))
                zos.write("<h1>Converted HTML</h1>".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("gradle-9.9.4/docs/userguide/y.html"))
                zos.write("<h1>Y</h1>".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("gradle-9.9.4/docs/userguide/y.md"))
                zos.write("# Gradle's Markdown".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("gradle-9.9.4/docs/userguide/notes.md"))
                zos.write("no HTML sibling".toByteArray())
                zos.closeEntry()
            }

            val downloader = mockk<DistributionDownloaderService>()
            coEvery { with(any<ProgressReporter>()) { downloader.downloadDocs("9.9.4") } } returns zipPath
            val service = DefaultContentExtractorService(downloader, HtmlConverter(DefaultMarkdownService()), GradleMcpEnvironment(tempDir))

            val entries = with(ProgressReporter.PRINTLN) { service.extractEntries("9.9.4").toList() }.map { it.first }
            assertEquals(listOf("userguide/x.html", "userguide/y.html", "userguide/notes.md"), entries)
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `ensureProcessed extracts and converts docs`() = runTest {
        val tempDir = Files.createTempDirectory("gradle-mcp-test-extract")
        try {
            val environment = GradleMcpEnvironment(tempDir)

            val zipPath = tempDir.resolve("test-docs.zip")
            val baos = ByteArrayOutputStream()
            ZipOutputStream(baos).use { zos ->
                // Userguide
                zos.putNextEntry(ZipEntry("docs/userguide/index.html"))
                zos.write("<h1>Userguide</h1>".toByteArray())
                zos.closeEntry()

                // DSL
                zos.putNextEntry(ZipEntry("docs/dsl/Project.html"))
                zos.write("<h1>Project</h1>".toByteArray())
                zos.closeEntry()

                // Kotlin DSL
                zos.putNextEntry(ZipEntry("docs/kotlin-dsl/Project.html"))
                zos.write("<h1>Kotlin Project</h1>".toByteArray())
                zos.closeEntry()

                // Release notes
                zos.putNextEntry(ZipEntry("docs/release-notes.html"))
                zos.write("<h1>Release Notes</h1>".toByteArray())
                zos.closeEntry()

                // Sample
                zos.putNextEntry(ZipEntry("docs/samples/sample_foo.html"))
                zos.write("<h1>Sample Foo</h1>".toByteArray())
                zos.closeEntry()

                // Nested sample zip
                val nestedBaos = ByteArrayOutputStream()
                ZipOutputStream(nestedBaos).use { nzos ->
                    nzos.putNextEntry(ZipEntry("build.gradle"))
                    nzos.write("println 'hello'".toByteArray())
                    nzos.closeEntry()
                }
                zos.putNextEntry(ZipEntry("docs/samples/zips/sample_foo-kotlin-dsl.zip"))
                zos.write(nestedBaos.toByteArray())
                zos.closeEntry()

                // Binary (should be included now)
                zos.putNextEntry(ZipEntry("docs/userguide/image.png"))
                zos.write(byteArrayOf(1, 2, 3))
                zos.closeEntry()
            }
            Files.write(zipPath, baos.toByteArray())

            val downloader = mockk<DistributionDownloaderService>()
            coEvery {
                with(any<ProgressReporter>()) {
                    downloader.downloadDocs("9.4.0")
                }
            } returns zipPath

            val markdownService = DefaultMarkdownService()
            val htmlConverter = HtmlConverter(markdownService)
            val service = DefaultContentExtractorService(downloader, htmlConverter, environment)

            val convertedDir = tempDir.resolve("cache/reading_gradle_docs/9.4.0/converted")
            with(ProgressReporter.PRINTLN) {
                service.extractEntries("9.4.0").collect { (path, bytes) ->
                    val isHtml = path.endsWith(".html")
                    val targetPath = if (isHtml) path.replace(".html", ".md") else path
                    val processedBytes = if (isHtml) htmlConverter.convert(String(bytes), DocsKind.USERGUIDE).toByteArray() else bytes
                    val outFile = convertedDir.resolve(targetPath)
                    Files.createDirectories(outFile.parent)
                    outFile.writeText(String(processedBytes))
                }
            }
            // Check extractions
            assertEquals("# Userguide", convertedDir.resolve("userguide/index.md").readText().trim())
            assertEquals("# Project", convertedDir.resolve("dsl/Project.md").readText().trim())
            assertEquals("# Kotlin Project", convertedDir.resolve("kotlin-dsl/Project.md").readText().trim())
            assertEquals("# Release Notes", convertedDir.resolve("release-notes.md").readText().trim())

            // Sample description
            assertEquals("# Sample Foo", convertedDir.resolve("samples/sample_foo/README.md").readText().trim())

            // Nested sample zip
            assertEquals("println 'hello'", convertedDir.resolve("samples/sample_foo/kotlin-dsl/build.gradle").readText().trim())

            // Binary included
            assertTrue(convertedDir.resolve("userguide/image.png").exists(), "Image should be extracted")

        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
