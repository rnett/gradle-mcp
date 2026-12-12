package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.DI
import dev.rnett.gradle.mcp.GradleMcpEnvironment
import dev.rnett.gradle.mcp.dependencies.gradle.docs.DefaultGradleDocsService
import dev.rnett.gradle.mcp.dependencies.gradle.docs.GradleDocsService
import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import dev.rnett.gradle.mcp.fixtures.mcp.McpServerFixture
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.koin.core.module.Module
import org.koin.dsl.module
import org.koin.dsl.onClose
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * In a client with a call limit, a first `gradle_docs` read still waiting for its version's download returns saying so, and the
 * download carries on, so a later read gets the page without downloading again.
 */
class GradleDocsFirstReadTest : BaseMcpServerTest() {

    private val version = "9.99.0"
    private val downloads = AtomicInteger()
    private val releaseDownload = CompletableDeferred<Unit>()

    private val docsZip: ByteArray = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("gradle-$version/docs/userguide/first_read.html"))
            zip.write("<html><body><h1>First Read</h1><p>The page a first read waits for.</p></body></html>".toByteArray())
            zip.closeEntry()
        }
    }.toByteArray()

    override fun createTestModules(): List<Module> = super.createTestModules() + module {
        single { GradleMcpEnvironment(tempDir) }
        single<HttpClient> {
            HttpClient(MockEngine { request ->
                if (request.url.toString().endsWith("gradle-$version-docs.zip")) {
                    downloads.incrementAndGet()
                    releaseDownload.await()
                    respond(docsZip, HttpStatusCode.OK)
                } else {
                    respond("", HttpStatusCode.NotFound)
                }
            })
        }
        single<GradleDocsService> { DefaultGradleDocsService(get(), get(), get(), get()) } onClose { it?.close() }
    }

    override fun createFixture(): McpServerFixture = McpServerFixture(
        koinModules = listOf(DI.createModule(createTestConfig())) + createTestModules(),
        callBound = { 1.seconds }
    )

    private suspend fun readPage(): CallToolResult =
        server.client.callTool(ToolNames.GRADLE_DOCS, mapOf("path" to "userguide/first_read.md", "version" to version)) as CallToolResult

    private val CallToolResult.text: String get() = content.filterIsInstance<TextContent>().joinToString("\n") { it.text!! }

    @Test
    fun `a first read still preparing returns saying so, and a later read gets the page from the one download`() = runTest(timeout = 2.minutes) {
        val first = readPage()
        assertFalse(first.isError == true, first.text)
        assertTrue(first.text.startsWith("The docs for Gradle $version are still being downloaded and indexed."), first.text)

        releaseDownload.complete(Unit)
        // Read again as an agent would, until the preparation the first read left running has finished.
        val page = withContext(Dispatchers.Default) {
            withTimeout(1.minutes) {
                var result: CallToolResult
                do {
                    result = readPage()
                } while (result.text.startsWith("The docs for Gradle $version are still being"))
                result
            }
        }

        assertFalse(page.isError == true, page.text)
        assertTrue("The page a first read waits for." in page.text, page.text)
        assertEquals(1, downloads.get(), "The first read's download should be the only one")
    }
}
