package dev.rnett.gradle.mcp

import io.ktor.server.engine.CommandLineConfig
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class HttpBindAddressTest {

    @Test
    fun `HTTP transports bind only to loopback by default`() {
        // The Sse and StreamableHttp transports build their server from these args via EngineMain.createServer.
        val connectors = CommandLineConfig(emptyArray()).engineConfig.connectors

        assertEquals(1, connectors.size, "connectors: $connectors")
        assertEquals("127.0.0.1", connectors.single().host)
        assertEquals(47813, connectors.single().port)
    }

    @Test
    fun `-host overrides the loopback bind`() {
        val connectors = CommandLineConfig(arrayOf("-host=0.0.0.0")).engineConfig.connectors

        assertEquals("0.0.0.0", connectors.single().host)
    }
}
