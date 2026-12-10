package dev.rnett.gradle.mcp.repl

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KotlinReplApiTest {

    private val linkageError = RuntimeException("Exception while generating code", NoSuchMethodError("K2ReplCompiler.<init>"))

    @Test
    fun `a LinkageError on a Kotlin newer than the worker's says to update gradle-mcp`() {
        assertEquals(
            "Kotlin 2.6.0 is newer than this gradle-mcp supports (up to 2.5.0), and its REPL changed in a way this gradle-mcp can't use. " +
                    "Update gradle-mcp to a release that supports Kotlin 2.6.0. The error was: java.lang.NoSuchMethodError: K2ReplCompiler.<init>",
            KotlinReplApi.unsupportedKotlinMessage(linkageError, "2.6.0", valueClassFixLoaded = false, newestSupported = "2.5.0")
        )
    }

    @Test
    fun `a LinkageError on a newer Kotlin with the value-class fix loaded says how to turn the fix off`() {
        assertEquals(
            "Kotlin 2.6.0 is newer than this gradle-mcp supports (up to 2.5.0), and its REPL changed in a way this gradle-mcp can't use. " +
                    "Update gradle-mcp to a release that supports Kotlin 2.6.0. Until then, `start` the session again with `valueClassFix` set to `false`: " +
                    "the compiler plugin behind that fix may be what this Kotlin broke. The error was: java.lang.NoSuchMethodError: K2ReplCompiler.<init>",
            KotlinReplApi.unsupportedKotlinMessage(linkageError, "2.6.0", valueClassFixLoaded = true, newestSupported = "2.5.0")
        )
    }

    @Test
    fun `a LinkageError on a supported Kotlin is reported as it is`() {
        assertNull(KotlinReplApi.unsupportedKotlinMessage(linkageError, "2.5.0", valueClassFixLoaded = true, newestSupported = "2.5.0"))
        assertNull(KotlinReplApi.unsupportedKotlinMessage(linkageError, "2.2.21", valueClassFixLoaded = true, newestSupported = "2.5.0"))
        assertNull(KotlinReplApi.unsupportedKotlinMessage(linkageError, "2.5.0-RC", valueClassFixLoaded = true, newestSupported = "2.5.0"))
    }

    @Test
    fun `other failures on a newer Kotlin are reported as they are`() {
        assertNull(KotlinReplApi.unsupportedKotlinMessage(IllegalStateException("boom"), "2.6.0", valueClassFixLoaded = true, newestSupported = "2.5.0"))
    }

    @Test
    fun `the worker's own Kotlin creates the compiler and evaluator`() {
        // The catalog's Kotlin is on the test classpath, so this is the current API's branch; the older ones are covered by the
        // REPL integration tests on each supported Kotlin line.
        assertEquals("kotlin.script.experimental.jvm.K2ReplEvaluator", KotlinReplApi.createEvaluator()::class.java.name)
    }
}
