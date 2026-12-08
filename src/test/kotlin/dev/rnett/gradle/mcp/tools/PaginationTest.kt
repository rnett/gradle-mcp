package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.mcp.McpServerComponent
import io.mockk.mockk
import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PaginationTest {

    private val component = mockk<McpServerComponent>()

    @Test
    fun `test paginate items from start`() {
        val items = listOf("a", "b", "c", "d", "e")
        val pagination = PaginationInput(offset = 1, limit = 2)

        val output = component.paginate(items, pagination, itemName = "letters")

        assertContains(output, "b")
        assertContains(output, "c")
        assertContains(output, "letters 2 to 3 of 5")
        assertContains(output, "To see more results, use: `offset=3`, `limit=2`")
    }

    @Test
    fun `test paginate text by lines from start`() {
        val text = "line1\nline2\nline3\nline4\nline5"
        val pagination = PaginationInput(offset = 1, limit = 2)

        val output = component.paginateText(text, pagination, unit = PaginationUnit.LINES)

        assertContains(output, "line2")
        assertContains(output, "line3")
        assertContains(output, "lines 2 to 3 of 5")
    }

    @Test
    fun `a line longer than the budget still comes back whole`() {
        val longLine = "x".repeat(MAX_TEXT_PAGE_CHARS + 10)
        val page = pageLines("$longLine\nnext", PaginationInput.ALL_LINES)

        assertEquals(longLine, page.window)
        assertContains(page.footer, "`offset=1`, `limit=1`")
    }

    @Test
    fun `a page of items stops before the item that would pass maxChars`() {
        val items = List(10) { "$it".repeat(80) }

        val output = component.paginate(items, PaginationInput(limit = 10), itemName = "rows", maxChars = 300)

        assertTrue(output.length <= 300, "Output was ${output.length} characters:\n$output")
        assertContains(output, items[1])
        assertFalse(output.contains(items[2]), "Output:\n$output")
        assertContains(output, "rows 1 to 2 of 10")
        assertContains(output, "`offset=2`, `limit=10`")
    }

    @Test
    fun `an item longer than maxChars on its own is cut at a line and says so`() {
        val big = List(100) { "line $it" }.joinToString("\n")

        val output = component.paginate(listOf(big, "next"), PaginationInput.DEFAULT_ITEMS, itemName = "rows", maxChars = 400, cutHint = " Narrow it.") { it }

        assertTrue(output.length <= 400, "Output was ${output.length} characters:\n$output")
        assertTrue(output.startsWith("line 0\nline 1\n"), "Output:\n$output")
        assertContains(output, "\n[Cut here: this one is longer than a page on its own, and the rest of it can't be paged to. Narrow it.]")
        assertFalse(output.contains("line 99"), "Output:\n$output")
        assertFalse(output.contains("\nnext"), "Output:\n$output")
        assertContains(output, "rows 1 to 1 of 2")
        assertContains(output, "`offset=1`")
    }

    @Test
    fun `test paginate text by characters from start`() {
        val text = "abcdefghij"
        val pagination = PaginationInput(offset = 2, limit = 3)

        val output = component.paginateText(text, pagination, unit = PaginationUnit.CHARACTERS)

        assertContains(output, "cde")
        assertContains(output, "characters 3 to 5 of 10")
    }
}
