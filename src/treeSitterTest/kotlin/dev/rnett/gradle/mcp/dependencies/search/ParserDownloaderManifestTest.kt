package dev.rnett.gradle.mcp.dependencies.search

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.exists
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ParserDownloaderManifestTest {

    @TempDir
    lateinit var tempDir: Path

    private val libraryBytes = "java library content".toByteArray()

    private val manifestJson: String
        get() {
            val hash = MessageDigest.getInstance("SHA-256").digest(libraryBytes).joinToString("") { "%02x".format(it) }
            return """{"version": "1.0.0", "platforms": {}, "languages": {"java": {"group": "java", "sha256": "$hash"}}, "groups": {}}"""
        }

    private fun cacheLibrary(): Path = TreeSitterUtils.libPath(tempDir, "java").also { it.writeBytes(libraryBytes) }

    @Test
    fun `a saved manifest verifies a cached parser without any request`() = runTest {
        val library = cacheLibrary()
        tempDir.resolve("parsers.json").writeText(manifestJson)
        val requests = AtomicInteger()
        val offline = MockEngine {
            requests.incrementAndGet()
            throw IOException("offline")
        }
        val downloader = ParserDownloader(HttpClient(offline), "1.0.0", cacheDir = tempDir)

        assertEquals(library, downloader.ensureLanguage("java"))
        // A fetch started at construction would be awaited by the load, so this covers construction too.
        assertEquals(0, requests.get(), "Neither construction nor loading a verified cached parser may use the network")
    }

    @Test
    fun `a failed manifest fetch is retried by the next load`() = runTest {
        val library = cacheLibrary()
        val requests = AtomicInteger()
        val flaky = MockEngine {
            if (requests.incrementAndGet() == 1) {
                respond("", HttpStatusCode.ServiceUnavailable)
            } else {
                respond(manifestJson, HttpStatusCode.OK, headersOf("Content-Type", "application/json"))
            }
        }
        val downloader = ParserDownloader(HttpClient(flaky), "1.0.0", cacheDir = tempDir)

        assertFailsWith<IllegalStateException> { downloader.ensureLanguage("java") }
        assertEquals(library, downloader.ensureLanguage("java"))
        assertEquals(2, requests.get())
        assertTrue(tempDir.resolve("parsers.json").exists(), "A fetched manifest is saved for a later offline start")
    }
}
