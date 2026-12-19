package dev.rnett.gradle.mcp.e2e

import dev.rnett.gradle.mcp.DI
import dev.rnett.gradle.mcp.GradleVersionService
import dev.rnett.gradle.mcp.LatestStableGradleVersion
import dev.rnett.gradle.mcp.mcp.McpServerComponent
import dev.rnett.gradle.mcp.mcp.closeServer
import dev.rnett.gradle.mcp.runCatchingExceptCancellation
import dev.rnett.gradle.mcp.tools.ToolNames
import io.ktor.server.config.MapApplicationConfig
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.ClientOptions
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.testing.ChannelTransport
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.koin.core.KoinApplication
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class StubGradleVersionService(private val resolution: LatestStableGradleVersion) : GradleVersionService {
    val resolveLatestStableCalls = AtomicInteger()

    override suspend fun resolveLatestStable(): LatestStableGradleVersion {
        resolveLatestStableCalls.incrementAndGet()
        return resolution
    }

    override suspend fun resolveVersion(version: String?): String {
        val lower = version?.lowercase()
        return if (version == null || lower == "current" || lower == "latest") {
            resolveLatestStable().version
        } else {
            version
        }
    }
}

class LatestGradleVersionWiringE2ETest {

    private var koinApp: KoinApplication? = null
    private var server: Server? = null
    private var components: List<McpServerComponent>? = null
    private var client: Client? = null
    private var clientTransport: ChannelTransport? = null
    private var serverTransport: ChannelTransport? = null

    private fun config() = MapApplicationConfig(
        "gradle.maxConnections" to "10",
        "gradle.ttl" to "PT5M",
        "gradle.allowPublicScansPublishing" to "true"
    )

    private suspend fun startServer(stub: StubGradleVersionService) {
        val app = koinApplication {
            allowOverride(true)
            modules(
                DI.createModule(config()),
                module { single<GradleVersionService> { stub } }
            )
        }
        koinApp = app
        val koin = app.koin
        val resolvedServer = koin.get<Server>()
        server = resolvedServer
        components = koin.get<List<McpServerComponent>>()

        val transports = ChannelTransport.createLinkedPair()
        clientTransport = transports.clientTransport
        serverTransport = transports.serverTransport
        val sdkClient = Client(Implementation("gradle-mcp-test-client", "test"), ClientOptions())
        client = sdkClient
        resolvedServer.createSession(transports.serverTransport)
        sdkClient.connect(transports.clientTransport)
    }

    @AfterEach
    fun cleanup() {
        runBlocking {
            client?.let { runCatchingExceptCancellation { it.close() } }
            if (server != null && components != null) {
                runCatchingExceptCancellation { closeServer(server!!, components!!) }
            }
            clientTransport?.let { runCatchingExceptCancellation { it.close() } }
            serverTransport?.let { runCatchingExceptCancellation { it.close() } }
            koinApp?.close()
        }
    }

    @Test
    fun `fetched live latest stable version is wired into server instructions, tool descriptions stay version-insensitive`() = runBlocking {
        val stub = StubGradleVersionService(
            LatestStableGradleVersion("9.99.99", LatestStableGradleVersion.Source.FETCHED_LIVE)
        )
        startServer(stub)

        assertTrue(stub.resolveLatestStableCalls.get() >= 1, "resolveLatestStable should have been called during server wiring")

        // The live resolution is disclosed in the server instructions, not a tool description.
        val instructions = client!!.serverInstructions.orEmpty()
        assertContains(instructions, "The latest Gradle version is **9.99.99**.")
        assertFalse(instructions.contains("could not be verified"), "Live resolution must not carry the bundled-fallback caveat")

        val tools = client!!.listTools().tools
        val gradleDocs = tools.first { it.name == ToolNames.GRADLE_DOCS }.description.orEmpty()
        assertFalse(gradleDocs.contains("latest Gradle version"), "GRADLE_DOCS description should not state the latest Gradle version")
        assertFalse(gradleDocs.contains("9.99.99"), "GRADLE_DOCS description should not hard-code the fetched live version")
        assertFalse(gradleDocs.contains("https://services.gradle.org/versions/current"), "GRADLE_DOCS description should not reference the version-check endpoint")

        val gradle = tools.first { it.name == ToolNames.GRADLE }.description.orEmpty()
        assertFalse(gradle.contains("latest Gradle version"), "GRADLE description should not state the latest Gradle version")
        assertFalse(gradle.contains("9.99.99"), "GRADLE description should not hard-code the fetched live version")
        assertTrue(tools.none { it.name != ToolNames.GRADLE_DOCS && it.description.orEmpty().contains("9.99.99") })

        // The same sentence ends the session's first result, for clients that don't show the instructions.
        fun texts(result: CallToolResult) = result.content.map { (it as TextContent).text }
        val firstResult = texts(client!!.callTool(ToolNames.QUERY_BUILD, emptyMap()))
        assertEquals("The latest Gradle version is **9.99.99**.", firstResult.last().lines().first())
        assertTrue(texts(client!!.callTool(ToolNames.QUERY_BUILD, emptyMap())).none { it.contains("9.99.99") })
    }

    @Test
    fun `bundled fallback latest stable version is wired into server instructions, tool descriptions stay version-insensitive`() = runBlocking {
        val stub = StubGradleVersionService(
            LatestStableGradleVersion("8.88.88", LatestStableGradleVersion.Source.BUNDLED_FALLBACK)
        )
        startServer(stub)

        assertTrue(stub.resolveLatestStableCalls.get() >= 1, "resolveLatestStable should have been called during server wiring")

        // The bundled fallback is disclosed in the server instructions, clearly labeled as the bundled version.
        val instructions = client!!.serverInstructions.orEmpty()
        assertContains(instructions, "The latest Gradle version is **8.88.88** (this server's bundled Gradle version).")
        assertFalse(instructions.contains("could not be verified"), "Fallback instruction must not claim the check outcome")

        val tools = client!!.listTools().tools
        val gradleDocs = tools.first { it.name == ToolNames.GRADLE_DOCS }.description.orEmpty()
        assertFalse(gradleDocs.contains("latest Gradle version"), "GRADLE_DOCS description should not state the latest Gradle version")
        assertFalse(gradleDocs.contains("8.88.88"), "GRADLE_DOCS description should not hard-code the bundled fallback version")

        val gradle = tools.first { it.name == ToolNames.GRADLE }.description.orEmpty()
        assertFalse(gradle.contains("latest Gradle version"), "GRADLE description should not state the latest Gradle version")
        assertFalse(gradle.contains("8.88.88"), "GRADLE description should not hard-code the bundled fallback version")
        assertTrue(tools.none { it.name != ToolNames.GRADLE_DOCS && it.description.orEmpty().contains("8.88.88") })
    }
}
