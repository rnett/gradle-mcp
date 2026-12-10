package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.TestFixturesBuildConfig
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Kotlin 2.2.20, the compiler projects older than the floor fall back to. On Kotlin 2.2 the worker creates the compiler and
 * evaluator by reflection, and the compiler doesn't roll back a failed snippet itself.
 */
class Kotlin22ReplIntegrationTest : KotlinLineReplIntegrationTest(TestFixturesBuildConfig.KOTLIN_2_2_20_VERSION, composeVersion = "1.9.3", serializationVersion = "1.9.0") {

    private fun textOf(result: CallToolResult) =
        result.content.filterIsInstance<TextContent>().joinToString("\n") { it.text!! }

    @Test
    @Order(10)
    fun `a first snippet that fails to compile leaves the session working`() = runTest(timeout = 10.minutes) {
        val session = startSession()
        val failed = callRun("invalid code", session)
        assertTrue(failed.isError == true, "Expected a compile error, but got: ${textOf(failed)}")

        runSnippet("val x = 1", session)
        assertEquals("1", runSnippet("x", session).trim())
    }

    @Test
    @Order(11)
    fun `a name a snippet that threw declared is unresolved`() = runTest(timeout = 10.minutes) {
        val failed = callRun("val late: Int = error(\"late\")")
        assertTrue(failed.isError == true, "Expected a runtime error, but got: ${textOf(failed)}")

        val read = callRun("late")
        val text = textOf(read)
        assertTrue(read.isError == true && "Unresolved reference" in text, "Expected an unresolved reference, but got: $text")
    }

    @Test
    @Order(12)
    fun `the responder's image and render work with named and default arguments`() = runTest(timeout = 10.minutes) {
        val image = callRun(
            """
            val png = java.io.ByteArrayOutputStream()
            javax.imageio.ImageIO.write(java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB), "png", png)
            responder.image(png.toByteArray(), mime = "image/png")
            """.trimIndent()
        )
        assertTrue(image.isError != true && image.content.any { it is ImageContent && it.mimeType == "image/png" }, "Expected a PNG, but got: ${image.content}")

        val rendered = runSnippet("responder.render(\"rendered by the responder\")")
        assertTrue("rendered by the responder" in rendered, "Expected the rendered text, but got: $rendered")
    }
}
