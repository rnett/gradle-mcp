package dev.rnett.gradle.mcp.utils

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class EnvProviderTest {

    @Test
    @Tag("os")
    fun `the system's shell reads back a variable the server was started with`() {
        // Set on every test task in build.gradle.kts; the `=` checks the parser splits on the first one only.
        val env = DefaultEnvProvider.readShellEnvironment()

        assertEquals("shell read value=1", env["GRADLE_MCP_OS_TEST_VAR"])
    }
}
