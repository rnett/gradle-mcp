package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.mcp.McpServerComponent
import io.mockk.mockk
import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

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
    fun `test paginate text by characters from start`() {
        val text = "abcdefghij"
        val pagination = PaginationInput(offset = 2, limit = 3)

        val output = component.paginateText(text, pagination, unit = PaginationUnit.CHARACTERS)

        assertContains(output, "cde")
        assertContains(output, "characters 3 to 5 of 10")
    }
}
