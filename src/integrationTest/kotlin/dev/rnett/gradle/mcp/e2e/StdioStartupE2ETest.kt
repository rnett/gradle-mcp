package dev.rnett.gradle.mcp.e2e

import dev.rnett.gradle.mcp.Application
import dev.rnett.gradle.mcp.Transport
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.ClientOptions
import io.modelcontextprotocol.kotlin.sdk.client.StdioClientTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.PipedInputStream
import java.nio.file.Path
import java.io.PipedOutputStream
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds


class StdioStartupE2ETest {

    @TempDir
    lateinit var home: Path

    @AfterEach
    fun cleanup() {
    }

    @Test
    fun `application starts with stdio transport and client can initialize`() = runBlocking {
        withUserHome(home) { startAndInitialize() }
    }

    private suspend fun startAndInitialize() {
        withTimeout(10.seconds) {
            val serverInReader = PipedInputStream()
            val clientOutWriter = PipedOutputStream(serverInReader)

            val clientInReader = PipedInputStream()
            val serverOutWriter = PipedOutputStream(clientInReader)

            val serverIn = serverInReader.asSource().buffered()
            val serverOut = serverOutWriter.asSink().buffered()

            val clientIn = clientInReader.asSource().buffered()
            val clientOut = clientOutWriter.asSink().buffered()

            // Keep logback's status messages off stdout, which carries the transport
            System.setProperty("logback.statusListenerClass", "dev.rnett.gradle.mcp.logging.StderrStatusListener")

            val application = Application(emptyArray(), Transport.Stdio(serverIn, serverOut))
            try {
                val serverJob = launch(Dispatchers.IO) {
                    System.setProperty("gradle.maxConnections", "4")
                    System.setProperty("gradle.ttl", "PT5M")
                    System.setProperty("gradle.allowPublicScansPublishing", "true")

                    application.start()
                }

                val client = Client(
                    Implementation("test-client", "1.0"),
                    ClientOptions()
                )

                val transport = StdioClientTransport(clientIn, clientOut)
                client.connect(transport)

                val tools = client.listTools()
                assertTrue(tools.tools.isNotEmpty(), "Tools should not be empty")

                client.close()
                application.stop()
                serverJob.cancel()
            } finally {
                // pipes will be closed by transports/client
            }
        }
    }
}
