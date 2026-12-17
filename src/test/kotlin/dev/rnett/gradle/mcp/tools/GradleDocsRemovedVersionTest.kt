package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.GradleMcpEnvironment
import dev.rnett.gradle.mcp.dependencies.gradle.docs.DefaultGradleDocsService
import dev.rnett.gradle.mcp.dependencies.gradle.docs.GradleDocsService
import dev.rnett.gradle.mcp.dependencies.gradle.docs.docsDoneMarker
import dev.rnett.gradle.mcp.dependencies.gradle.docs.removeUnusedDocsVersions
import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.koin.core.module.Module
import org.koin.dsl.module
import org.koin.dsl.onClose
import java.io.ByteArrayOutputStream
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.setLastModifiedTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** A version the sweep removed is downloaded and indexed again by its next call. */
class GradleDocsRemovedVersionTest : BaseMcpServerTest() {

    private val version = "9.98.0"
    private val downloads = AtomicInteger()

    private val docsZip: ByteArray = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("gradle-$version/docs/userguide/removed.html"))
            zip.write("<html><body><h1>Removed</h1><p>The page read again after a sweep.</p></body></html>".toByteArray())
            zip.closeEntry()
        }
    }.toByteArray()

    override fun createTestModules(): List<Module> = super.createTestModules() + module {
        single { GradleMcpEnvironment(tempDir) }
        single<HttpClient> {
            HttpClient(MockEngine { request ->
                if (request.url.toString().endsWith("gradle-$version-docs.zip")) {
                    downloads.incrementAndGet()
                    respond(docsZip, HttpStatusCode.OK)
                } else {
                    respond("", HttpStatusCode.NotFound)
                }
            })
        }
        single<GradleDocsService> { DefaultGradleDocsService(get(), get(), get(), get()) } onClose { it?.close() }
    }

    private suspend fun readPage(): CallToolResult =
        server.client.callTool(ToolNames.GRADLE_DOCS, mapOf("path" to "userguide/removed.md", "version" to version)) as CallToolResult

    private val CallToolResult.text: String get() = content.filterIsInstance<TextContent>().joinToString("\n") { it.text }

    @Test
    fun `a version removed by the sweep is downloaded and indexed again on its next call`() = runTest(timeout = 2.minutes) {
        val first = readPage()
        assertFalse(first.isError == true, first.text)
        assertEquals(1, downloads.get())

        val docsDir = GradleMcpEnvironment(tempDir).cacheDir.resolve("reading_gradle_docs")
        val versionDir = docsDir.resolve(version)
        docsDoneMarker(versionDir).setLastModifiedTime(FileTime.from(Instant.now().minus(Duration.ofDays(40))))
        removeUnusedDocsVersions(docsDir, Instant.now()) { Mutex() }
        assertEquals(listOf(".lock"), versionDir.listDirectoryEntries().map { it.name })

        val second = readPage()
        assertFalse(second.isError == true, second.text)
        assertTrue("The page read again after a sweep." in second.text, second.text)
        assertEquals(2, downloads.get(), "The removed version should be downloaded again")
    }
}
