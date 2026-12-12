package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.GradleMcpEnvironment
import dev.rnett.gradle.mcp.GradleVersionService
import dev.rnett.gradle.mcp.LatestStableGradleVersion
import dev.rnett.gradle.mcp.dependencies.gradle.docs.DefaultGradleDocsService
import dev.rnett.gradle.mcp.dependencies.gradle.docs.GradleDocsService
import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.koin.core.module.Module
import org.koin.dsl.module
import org.koin.dsl.onClose
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** A version with no docs archive fails saying what to name instead; any other failed download keeps its own error. */
class GradleDocsNotFoundTest : BaseMcpServerTest() {

    private object LatestIs994 : GradleVersionService {
        private val latest = LatestStableGradleVersion("9.9.4", LatestStableGradleVersion.Source.FETCHED_LIVE)
        override suspend fun resolveVersion(version: String?): String = version ?: latest.version
        override suspend fun resolveLatestStable(): LatestStableGradleVersion = latest
    }

    override fun createTestModules(): List<Module> = super.createTestModules() + module {
        single { GradleMcpEnvironment(tempDir) }
        single<GradleVersionService> { LatestIs994 }
        single<HttpClient> {
            HttpClient(MockEngine { request ->
                val url = request.url.toString()
                when {
                    // Gradle sends a name it doesn't know to downloads.gradle.org, which 404s.
                    url == "https://services.gradle.org/distributions/gradle-9.2-docs.zip" ->
                        respond("", HttpStatusCode.MovedPermanently, headersOf(HttpHeaders.Location, "https://downloads.gradle.org/distributions/gradle-9.2-docs.zip"))

                    url.endsWith("gradle-8.14-docs.zip") -> respond("", HttpStatusCode.InternalServerError)
                    else -> respond("", HttpStatusCode.NotFound)
                }
            })
        }
        single<GradleDocsService> { DefaultGradleDocsService(get(), get(), get(), get()) } onClose { it?.close() }
    }

    private suspend fun search(version: String): CallToolResult =
        server.client.callTool(ToolNames.GRADLE_DOCS, mapOf("query" to "cache", "version" to version)) as CallToolResult

    private val CallToolResult.text: String get() = content.filterIsInstance<TextContent>().joinToString("\n") { it.text }

    private suspend fun assertSuggests(version: String, suggestion: String) {
        val result = search(version)
        assertEquals(true, result.isError, result.text)
        assertContains(result.text, "Gradle publishes no docs for version `$version`: $suggestion")
        assertContains(result.text, "gradle-$version-docs.zip")
    }

    @Test
    fun `a 9 minor without a patch number is offered with one`() = runTest {
        assertSuggests("9.2", "Gradle 9 and later name every release with a patch number, so try `9.2.0`.")
    }

    @Test
    fun `an 8 minor with a zero patch is offered without it`() = runTest {
        assertSuggests("8.10.0", "Gradle 8 and earlier name a minor's first release without a patch number, so try `8.10`.")
    }

    @Test
    fun `a version before 6_1 is told archives start there`() = runTest {
        assertSuggests("5.6", "docs archives start at Gradle 6.1, so earlier releases have none.")
    }

    @Test
    fun `a version newer than latest stable names the latest release`() = runTest {
        assertSuggests("9.15", "it's newer than the latest release, 9.9.4.")
    }

    @Test
    fun `any other missing version is no such release`() = runTest {
        assertSuggests("8.15", "no Gradle release has that name; the latest release is 9.9.4.")
    }

    @Test
    fun `a server error keeps its own error and suggests nothing`() = runTest {
        val result = search("8.14")
        assertEquals(true, result.isError, result.text)
        assertContains(result.text, "500")
        assertFalse("Gradle publishes no docs" in result.text, result.text)
    }
}
