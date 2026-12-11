package dev.rnett.gradle.mcp.mcp

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class ClientCallBoundTest {

    private fun assertBound(expected: Duration?, clientName: String?, sharedServer: Boolean) =
        assertEquals(expected, clientCallBound(clientName, sharedServer), "$clientName (sharedServer=$sharedServer)")

    @Test
    fun `each client gets its own bound on either transport`() {
        for (shared in listOf(false, true)) {
            assertBound(270.seconds, "codex-mcp-client", shared)
            assertBound(150.seconds, "antigravity-client", shared)
            assertBound(50.seconds, "local-agent-mode-gradle", shared)
            assertBound(null, "opencode", shared)
            assertBound(null, "pi", shared)
        }
    }

    @Test
    fun `claude-code is bounded only on the shared server`() {
        assertBound(null, "claude-code", sharedServer = false)
        assertBound(50.seconds, "claude-code", sharedServer = true)
    }

    @Test
    fun `an unknown or missing name gets the default bound`() {
        for (shared in listOf(false, true)) {
            assertBound(150.seconds, "some-other-client", shared)
            assertBound(150.seconds, null, shared)
        }
    }
}
