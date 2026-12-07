package dev.rnett.gradle.mcp.maven

import dev.rnett.gradle.mcp.DI
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.time.LocalDate
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class DefaultDepsDevServiceTest {

    private suspend fun getVersions(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData
    ): List<DepsDevVersion>? {
        val client = HttpClient(MockEngine(handler)) {
            install(ContentNegotiation) { json(DI.json) }
        }
        return client.use { DefaultDepsDevService(it).getMavenVersions("com.squareup.okhttp3", "okhttp") }
    }

    @Test
    fun `a 200 parses the versions newest first`() = runTest {
        val versions = getVersions { request ->
            assertEquals("/v3/systems/maven/packages/com.squareup.okhttp3%3Aokhttp", request.url.encodedPath)
            respond(
                """
                    {
                      "packageKey": {"system": "MAVEN", "name": "com.squareup.okhttp3:okhttp"},
                      "versions": [
                        {"versionKey": {"system": "MAVEN", "name": "com.squareup.okhttp3:okhttp", "version": "4.12.0"}, "publishedAt": "2023-10-16T22:10:00Z"},
                        {"versionKey": {"system": "MAVEN", "name": "com.squareup.okhttp3:okhttp", "version": "5.0.0"}, "publishedAt": "2025-07-02T12:00:00Z"},
                        {"versionKey": {"system": "MAVEN", "name": "com.squareup.okhttp3:okhttp", "version": "4.11.0"}, "publishedAt": "2023-04-22T09:00:00Z"}
                      ]
                    }
                """.trimIndent(),
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }

        assertEquals(
            listOf(
                DepsDevVersion("5.0.0", LocalDate.of(2025, 7, 2)),
                DepsDevVersion("4.12.0", LocalDate.of(2023, 10, 16)),
                DepsDevVersion("4.11.0", LocalDate.of(2023, 4, 22))
            ),
            versions
        )
    }

    @Test
    fun `a version without a publish date is kept, ahead of the dated ones`() = runTest {
        val versions = getVersions {
            respond(
                """
                    {
                      "packageKey": {"system": "MAVEN", "name": "com.squareup.okhttp3:okhttp"},
                      "versions": [
                        {"versionKey": {"system": "MAVEN", "name": "com.squareup.okhttp3:okhttp", "version": "4.12.0"}, "publishedAt": "2023-10-16T22:10:00Z"},
                        {"versionKey": {"system": "MAVEN", "name": "com.squareup.okhttp3:okhttp", "version": "5.1.0"}},
                        {"versionKey": {"system": "MAVEN", "name": "com.squareup.okhttp3:okhttp", "version": "5.0.0"}, "publishedAt": "2025-07-02T12:00:00Z"}
                      ]
                    }
                """.trimIndent(),
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }

        assertEquals(
            listOf(
                DepsDevVersion("5.1.0", null),
                DepsDevVersion("5.0.0", LocalDate.of(2025, 7, 2)),
                DepsDevVersion("4.12.0", LocalDate.of(2023, 10, 16))
            ),
            versions
        )
    }

    @Test
    fun `a 404 with a plain-text body reads as no such package`() = runTest {
        val versions = getVersions {
            respond("package not found", HttpStatusCode.NotFound, headersOf(HttpHeaders.ContentType, "text/plain"))
        }

        assertNull(versions)
    }

    @Test
    fun `a 429 throws, naming the status and saying to wait`() = runTest {
        val e = assertFailsWith<DepsDevStatusException> {
            getVersions { respond("rate limited", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.ContentType, "text/plain")) }
        }

        assertEquals(HttpStatusCode.TooManyRequests, e.status)
        assertContains(e.message.orEmpty(), "429 Too Many Requests")
        assertContains(e.message.orEmpty(), "wait a little before retrying")
    }

    @Test
    fun `a 503 throws, naming the status`() = runTest {
        val e = assertFailsWith<DepsDevStatusException> {
            getVersions { respond("unavailable", HttpStatusCode.ServiceUnavailable, headersOf(HttpHeaders.ContentType, "text/plain")) }
        }

        assertEquals(HttpStatusCode.ServiceUnavailable, e.status)
        assertEquals("deps.dev answered 503 Service Unavailable", e.message)
    }
}
