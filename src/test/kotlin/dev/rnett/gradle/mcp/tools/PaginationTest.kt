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
        assertFalse(output.contains(PAGE_SIZE_NOTE), output)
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
    fun `a line longer than the budget is cut within a page and says so`() {
        // A surrogate pair straddles the cut, so a cut counting chars rather than pairs would split it.
        val longLine = "x".repeat(MAX_TEXT_PAGE_BYTES - 200) + "😀".repeat(1_000)
        val page = pageLines("$longLine\nnext", PaginationInput.ALL_LINES, cutHint = " Read the file.")

        assertTrue(page.window.utf8Size() <= MAX_TEXT_PAGE_BYTES, "Window was ${page.window.utf8Size()} bytes")
        val (kept, note) = page.window.split("\n")
        assertTrue(longLine.startsWith(kept), "The window should start with the line's start")
        assertFalse(kept.last().isHighSurrogate(), "The cut split a surrogate pair")
        assertEquals("[Cut here: this line is ${longLine.length} characters, longer than a page, and the rest of it can't be paged to. Read the file.]", note)
        assertContains(page.footer, "`offset=1`, `limit=1`")
    }

    @Test
    fun `a page of multi-byte lines stops within the budget in bytes`() {
        // Each line is 100 characters but 300 bytes of UTF-8, so a count of characters would take three times too many.
        val text = List(200) { "語".repeat(100) }.joinToString("\n")

        val page = pageLines(text, PaginationInput.ALL_LINES)

        val shown = page.window.lines().size
        assertTrue(page.window.utf8Size() <= MAX_TEXT_PAGE_BYTES, "Window was ${page.window.utf8Size()} bytes")
        assertEquals(MAX_TEXT_PAGE_BYTES / 301, shown)
        assertContains(page.footer, "`offset=$shown`, `limit=$shown`")
        assertContains(page.footer, PAGE_SIZE_NOTE)
    }

    @Test
    fun `a page of lines its limit ends has no size note`() {
        val text = List(200) { "語".repeat(100) }.joinToString("\n")

        val page = pageLines(text, PaginationInput(limit = 5))

        assertEquals(5, page.window.lines().size)
        assertFalse(page.footer.contains(PAGE_SIZE_NOTE), page.footer)
    }

    @Test
    fun `a page of items stops before the item that would pass maxBytes`() {
        val items = List(10) { "$it".repeat(80) }

        val output = component.paginate(items, PaginationInput(limit = 10), itemName = "rows", maxBytes = 350)

        assertTrue(output.utf8Size() <= 350, "Output was ${output.utf8Size()} bytes:\n$output")
        assertContains(output, items[1])
        assertFalse(output.contains(items[2]), "Output:\n$output")
        assertContains(output, "rows 1 to 2 of 10")
        assertContains(output, PAGE_SIZE_NOTE)
        assertContains(output, "`offset=2`, `limit=10`")
    }

    @Test
    fun `a page of items stops within the page budget by default`() {
        val items = List(20) { "é".repeat(1_000) }

        val output = component.paginate(items, PaginationInput.DEFAULT_ITEMS, itemName = "rows")

        assertTrue(output.utf8Size() <= MAX_TEXT_PAGE_BYTES, "Output was ${output.utf8Size()} bytes")
        assertContains(output, "rows 1 to 4 of 20")
        assertContains(output, "`offset=4`, `limit=20`")
    }

    @Test
    fun `an item longer than maxBytes on its own is cut at a line and says so`() {
        val big = List(100) { "line $it" }.joinToString("\n")

        val output = component.paginate(listOf(big, "next"), PaginationInput.DEFAULT_ITEMS, itemName = "rows", maxBytes = 400, cutHint = " Narrow it.") { it }

        assertTrue(output.utf8Size() <= 400, "Output was ${output.utf8Size()} bytes:\n$output")
        assertTrue(output.startsWith("line 0\nline 1\n"), "Output:\n$output")
        assertContains(output, "\n[Cut here: this one is longer than a page on its own, and the rest of it can't be paged to. Narrow it.]")
        assertFalse(output.contains("line 99"), "Output:\n$output")
        assertFalse(output.contains("\nnext"), "Output:\n$output")
        assertContains(output, "rows 1 to 1 of 2")
        assertContains(output, "`offset=1`")
    }

    @Test
    fun `a one-line item longer than maxBytes is cut within its line and says so`() {
        val longLine = "x".repeat(20_000)

        val output = component.paginate(listOf(longLine, "next"), PaginationInput.DEFAULT_ITEMS, itemName = "rows", cutHint = " Narrow it.") { it }

        assertTrue(output.utf8Size() <= MAX_TEXT_PAGE_BYTES, "Output was ${output.utf8Size()} bytes")
        assertTrue(output.startsWith("xxxx"), "Output started: ${output.take(100)}")
        assertContains(output, "x\n[Cut here: this one is longer than a page on its own, and the rest of it can't be paged to. Narrow it.]")
        assertFalse(output.contains("\nnext"), "Output ended: ${output.takeLast(300)}")
        assertContains(output, "rows 1 to 1 of 2")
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
