package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.fixtures.gradle.testKotlinProject
import dev.rnett.gradle.mcp.tools.MAX_TEXT_PAGE_CHARS
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * What the `kotlin_repl` tool returns for snippets whose result is awkward to show: a value that can't be turned into text,
 * output without a final newline, and a result longer than a page.
 */
class ReplSnippetResultIntegrationTest : BaseReplIntegrationTest() {

    @BeforeAll
    fun setupProject() = runBlocking {
        initProject(testKotlinProject {
            settings("rootProject.name = \"snippet-result-test\"")
        })
        startRepl()
    }

    private suspend fun runText(code: String): Pair<Boolean, String> {
        val result = callRun(code)
        return (result.isError == true) to result.content.filterIsInstance<TextContent>().joinToString("\n") { it.text!! }
    }

    @Test
    fun `a value whose toString throws fails the snippet, keeps its declarations and the session`() = runTest(timeout = 10.minutes) {
        for ((name, thrown) in listOf("Broken" to "IllegalStateException(\"no string\")", "Deep" to "StackOverflowError(\"deep\")")) {
            val (isError, text) = runText(
                """
                class $name { override fun toString(): String = throw $thrown }
                val kept$name = 41
                $name()
                """.trimIndent()
            )
            assertTrue(isError && "Runtime Error: The snippet ran and its declarations are kept, but its value couldn't be shown" in text, "$name: $text")

            assertTrue(runSnippet("kept$name + 1").contains("42"), "$name: the snippet's declaration should be kept")
        }
    }

    @Test
    fun `output without a final newline comes back with its own snippet`() = runTest(timeout = 10.minutes) {
        val printed = runSnippet("print(\"done\")")
        assertTrue(printed.contains("STDOUT: done"), "Expected the snippet's own output, but got: $printed")

        val next = runSnippet("println(\"next\")")
        assertFalse(next.contains("done"), "The next snippet's output shouldn't carry the earlier one's: $next")
        assertTrue(next.contains("STDOUT: next"), next)
    }

    @Test
    fun `a long result is cut to a page that keeps the value's end`() = runTest(timeout = 10.minutes) {
        val (isError, text) = runText(
            """
            repeat(3) { println("p".repeat(20_000)) }
            "v".repeat(40_000) + "THE_END"
            """.trimIndent()
        )

        assertFalse(isError, text)
        assertTrue(text.length <= MAX_TEXT_PAGE_CHARS, "The result should fit a page, but was ${text.length} characters")
        assertTrue(text.startsWith("STDOUT: ppp"), "The printed output's start should be kept: ${text.take(100)}")
        assertTrue("[Cut here: " in text, "The result should say it was cut")
        assertTrue("THE_END" in text.takeLast(100), "The value's end should be kept: ${text.takeLast(100)}")
    }
}
