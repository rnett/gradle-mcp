package dev.rnett.gradle.mcp.tools.dependencies

import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import dev.rnett.gradle.mcp.maven.DepsDevService
import dev.rnett.gradle.mcp.maven.DepsDevStatusException
import dev.rnett.gradle.mcp.maven.DepsDevVersion
import dev.rnett.gradle.mcp.tools.ToolNames
import io.ktor.http.HttpStatusCode
import io.mockk.coEvery
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.McpException
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.nio.channels.UnresolvedAddressException
import java.time.LocalDate
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

class DependencySearchToolsTest : BaseMcpServerTest() {

    private lateinit var depsDevService: DepsDevService

    @BeforeEach
    fun setupTest() {
        depsDevService = server.koin.get()
    }

    private suspend fun callToolResult(block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): CallToolResult =
        server.client.callTool(ToolNames.LOOKUP_MAVEN_VERSIONS, buildJsonObject(block))

    private suspend fun callTool(block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): String =
        callToolResult(block).text

    private val CallToolResult.text: String get() = (content.first() as TextContent).text

    @Test
    fun `returns versions sorted most-recent first with publish dates`() = runTest {
        coEvery { depsDevService.getMavenVersions("org.jetbrains.kotlin", "kotlin-stdlib") } returns listOf(
            DepsDevVersion("2.0.0", LocalDate.of(2024, 5, 1)),
            DepsDevVersion("1.9.20", LocalDate.of(2023, 11, 1)),
            DepsDevVersion("1.9.0", LocalDate.of(2023, 6, 1))
        )

        val result = callTool { put("coordinates", "org.jetbrains.kotlin:kotlin-stdlib") }

        assertContains(result, "Versions for org.jetbrains.kotlin:kotlin-stdlib:")
        assertContains(result, "- 2.0.0 (2024-05-01)")
        assertContains(result, "- 1.9.20 (2023-11-01)")
        assertContains(result, "- 1.9.0 (2023-06-01)")
        // No pagination footer when all items fit within the limit
        assertFalse(result.contains("offset="), "No pagination footer expected for small result set")
    }

    @Test
    fun `an undated version is listed, saying it isn't dated yet`() = runTest {
        coEvery { depsDevService.getMavenVersions("com.example", "library") } returns listOf(
            DepsDevVersion("2.0.0", null),
            DepsDevVersion("1.0.0", LocalDate.of(2024, 5, 1))
        )

        val result = callTool { put("coordinates", "com.example:library") }

        assertContains(result, "- 2.0.0 (not dated yet, likely a recent release)\n- 1.0.0 (2024-05-01)")
    }

    @Test
    fun `default limit of 5 is applied`() = runTest {
        val versions = (1..10).map { i ->
            DepsDevVersion("1.$i.0", LocalDate.of(2024, 1, i))
        }.sortedByDescending { it.publishedAt }
        coEvery { depsDevService.getMavenVersions("com.example", "library") } returns versions

        val result = callTool { put("coordinates", "com.example:library") }

        assertContains(result, "Pagination: Showing versions 1 to 5 of 10")
        assertContains(result, "offset=5")
    }

    @Test
    fun `explicit limit overrides default`() = runTest {
        val versions = (1..10).map { i ->
            DepsDevVersion("1.$i.0", LocalDate.of(2024, 1, i))
        }.sortedByDescending { it.publishedAt }
        coEvery { depsDevService.getMavenVersions("com.example", "library") } returns versions

        val result = callTool {
            put("coordinates", "com.example:library")
            put("pagination", buildJsonObject { put("limit", 3) })
        }

        assertContains(result, "Pagination: Showing versions 1 to 3 of 10")
    }

    @Test
    fun `pagination with offset returns correct slice`() = runTest {
        val versions = (1..20).map { i ->
            DepsDevVersion("1.$i.0", LocalDate.of(2024, 1, i))
        }.sortedByDescending { it.publishedAt }
        coEvery { depsDevService.getMavenVersions("com.example", "library") } returns versions

        val result = callTool {
            put("coordinates", "com.example:library")
            put("pagination", buildJsonObject {
                put("offset", 10)
                put("limit", 10)
            })
        }

        assertContains(result, "Pagination: Showing versions 11 to 20 of 20")
    }

    @Test
    fun `a known library with no versions says none were found`() = runTest {
        coEvery { depsDevService.getMavenVersions("ai.koog", "koog-agents") } returns emptyList()

        val result = callTool { put("coordinates", "ai.koog:koog-agents") }

        assertContains(result, "No versions found for ai.koog:koog-agents")
    }

    @Test
    fun `an unknown library is an answer that points at case, coverage and inspect_dependencies`() = runTest {
        coEvery { depsDevService.getMavenVersions("com.squareup.okhttp3", "OkHttp") } returns null

        val result = callToolResult { put("coordinates", "com.squareup.okhttp3:OkHttp") }

        assertNotEquals(true, result.isError, "An unknown library is an answer, not an error: ${result.text}")
        assertContains(result.text, "deps.dev has no library com.squareup.okhttp3:OkHttp")
        assertContains(result.text, "case-sensitive")
        assertContains(result.text, "Maven Central, Google's Maven repository and the Gradle Plugin Portal")
        assertContains(result.text, ToolNames.INSPECT_DEPENDENCIES)
        assertFalse(result.text.contains("No versions found"), result.text)
    }

    @Test
    fun `a status failure is an error that says the lookup failed`() = runTest {
        coEvery { depsDevService.getMavenVersions("com.example", "library") } throws
                DepsDevStatusException(HttpStatusCode.ServiceUnavailable)

        val result = callToolResult { put("coordinates", "com.example:library") }

        assertEquals(true, result.isError, result.text)
        assertContains(result.text, "The lookup of com.example:library on deps.dev failed: deps.dev answered 503 Service Unavailable")
        assertContains(result.text, "says nothing about whether the library has releases")
        assertFalse(result.text.contains("No versions found"), result.text)
    }

    @Test
    fun `a failure without a message names the exception type`() = runTest {
        coEvery { depsDevService.getMavenVersions("com.example", "library") } throws UnresolvedAddressException()

        val result = callToolResult { put("coordinates", "com.example:library") }

        assertEquals(true, result.isError, result.text)
        assertContains(result.text, "on deps.dev failed: UnresolvedAddressException")
        assertContains(result.text, "says nothing about whether the library has releases")
        assertFalse(result.text.contains("Unknown error"), result.text)
        assertFalse(result.text.contains("No versions found"), result.text)
    }

    @Test
    fun `a cancelled lookup produces no result`() = runTest {
        coEvery { depsDevService.getMavenVersions("com.example", "library") } throws CancellationException("cancelled")

        // The SDK answers a cancelled handler with a protocol error rather than a tool result.
        val error = assertFailsWith<McpException> { callToolResult { put("coordinates", "com.example:library") } }
        assertContains(error.message.orEmpty(), "cancelled")
    }

    @Test
    fun `new Central Portal packages are found via deps-dev`() = runTest {
        coEvery { depsDevService.getMavenVersions("ai.koog", "koog-agents") } returns listOf(
            DepsDevVersion("0.2.0", LocalDate.of(2025, 3, 1)),
            DepsDevVersion("0.1.0", LocalDate.of(2025, 1, 1))
        )

        val result = callTool { put("coordinates", "ai.koog:koog-agents") }

        assertContains(result, "Versions for ai.koog:koog-agents:")
        assertContains(result, "- 0.2.0 (2025-03-01)")
    }

    @Test
    fun `returns format error for invalid coordinates`() = runTest {
        val result = callTool { put("coordinates", "not-a-valid-coordinate") }

        assertContains(result, "group:artifact")
    }
}
