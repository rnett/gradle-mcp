package dev.rnett.gradle.mcp.dependencies.gradle.docs

import dev.rnett.gradle.mcp.GradleMcpEnvironment
import dev.rnett.gradle.mcp.PRINTLN
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.dependencies.gradle.DefaultDistributionDownloaderService
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.writeStringUtf8
import io.ktor.utils.io.writer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.nio.file.Files
import kotlin.io.path.exists
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class DistributionDownloaderServiceTest {

    @Test
    fun `downloadDocs downloads zip and moves to cache`() = runTest {
        val tempDir = Files.createTempDirectory("gradle-mcp-test-cache")
        val environment = GradleMcpEnvironment(tempDir)

        val mockEngine = MockEngine { request ->
            assertEquals("https://example.com/gradle-9.4.0-docs.zip", request.url.toString())
            respond(
                content = "dummy-zip-content",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/zip")
            )
        }
        val client = HttpClient(mockEngine)
        val service = DefaultDistributionDownloaderService(client, environment, "https://example.com/")

        val path = with(ProgressReporter.PRINTLN) {
            service.downloadDocs("9.4.0")
        }

        assertTrue(path.exists(), "Cache file should exist")
        assertEquals("dummy-zip-content", Files.readString(path))

        // Verify relative path
        val expectedRelative = "reading_gradle_docs/9.4.0/gradle-9.4.0-docs.zip"
        assertTrue(path.toString().replace("\\", "/").endsWith(expectedRelative), "Should follow expected cache structure")

        tempDir.toFile().deleteRecursively()
    }

    @Test
    fun `downloadDocs outlasts the client's request timeout`() = runTest {
        val tempDir = Files.createTempDirectory("gradle-mcp-test-cache")
        val environment = GradleMcpEnvironment(tempDir)

        val mockEngine = MockEngine {
            // Real time, so the body arrives well after the client's request timeout.
            val body = CoroutineScope(Dispatchers.Default).writer {
                repeat(5) {
                    channel.writeStringUtf8("chunk$it;")
                    channel.flush()
                    delay(100.milliseconds)
                }
            }.channel
            respond(content = body, status = HttpStatusCode.OK)
        }
        val client = HttpClient(mockEngine) {
            install(HttpTimeout) {
                requestTimeoutMillis = 200
            }
        }
        val service = DefaultDistributionDownloaderService(client, environment, "https://example.com/")

        val path = with(ProgressReporter.PRINTLN) {
            service.downloadDocs("9.4.0")
        }

        assertEquals("chunk0;chunk1;chunk2;chunk3;chunk4;", Files.readString(path))

        tempDir.toFile().deleteRecursively()
    }
}
