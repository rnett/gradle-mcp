package dev.rnett.gradle.mcp.e2e

import dev.rnett.gradle.mcp.Application
import dev.rnett.gradle.mcp.Transport
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.sse.SSE
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.ClientOptions
import io.modelcontextprotocol.kotlin.sdk.client.SseClientTransport
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.coroutineScope
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.random.Random
import kotlin.test.assertTrue


class SseStartupE2ETest {

    @TempDir
    lateinit var home: Path

    @AfterEach
    fun cleanup() {
    }

    @OptIn(DelicateCoroutinesApi::class)
    @Test
    suspend fun `application starts with sse transport and client can initialize`() = withUserHome(home) {
        coroutineScope {
            val port = Random.nextInt(6300, 6600)

            System.setProperty("ktor.deployment.port", port.toString())
            System.setProperty("gradle.maxConnections", "4")
            System.setProperty("gradle.ttl", "PT5M")
            System.setProperty("gradle.allowPublicScansPublishing", "true")

            val application = Application(arrayOf("$$-test-nowait"), Transport.Sse())
            application.start(false)

            val httpClient = HttpClient(CIO) {
                install(SSE)
            }
            val client = Client(
                Implementation("test-client", "1.0"),
                ClientOptions()
            )

            val transport = SseClientTransport(httpClient, "http://localhost:$port")
            try {
                client.connect(transport)

                val tools = client.listTools()
                assertTrue(tools.tools.isNotEmpty(), "Tools should not be empty")
            } finally {
                application.stop()
                httpClient.close()
            }
        }
    }
}
