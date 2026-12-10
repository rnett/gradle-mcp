package dev.rnett.gradle.mcp.tools

import io.modelcontextprotocol.kotlin.sdk.types.ContentBlock
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReplResultCollectorTest {

    private val note = Regex("""\n\[Cut here: (\d+) of this result's (\d+) characters were left out[^\]]*]\n""")

    private fun List<ContentBlock>.text() = filterIsInstance<TextContent>().joinToString("") { it.text!! }

    private fun collect(vararg parts: Any): List<ContentBlock> {
        val collector = ReplResultCollector()
        for (part in parts) {
            when (part) {
                is String -> collector.addText(part)
                is ImageContent -> collector.addImage(part)
            }
        }
        return collector.build()
    }

    /** The kept start, the kept end and the note's counts of [blocks]' text, which must hold exactly one note. */
    private fun split(blocks: List<ContentBlock>): Triple<String, String, Pair<Long, Long>> {
        val text = blocks.text()
        val match = note.findAll(text).single()
        val (leftOut, total) = match.destructured
        return Triple(text.substring(0, match.range.first), text.substring(match.range.last + 1), leftOut.toLong() to total.toLong())
    }

    @Test
    fun `text within the page comes back unchanged`() {
        val image = ImageContent("aW1n", "image/png")
        val start = "STDOUT: first\n"
        val end = "x".repeat(MAX_TEXT_PAGE_BYTES - start.length)

        assertEquals(listOf(TextContent(start), image, TextContent(end)), collect(start, image, end))
    }

    @Test
    fun `text over the page keeps two thirds of a page from its start and a third from its end`() {
        val original = (0 until 5_000).joinToString("") { "STDOUT: line $it\n" }

        val blocks = collect(*original.chunked(100).toTypedArray())
        val (start, end, counts) = split(blocks)

        assertTrue(blocks.text().utf8Size() <= MAX_TEXT_PAGE_BYTES, "The result should fit a page, but was ${blocks.text().utf8Size()} bytes")
        assertTrue(original.startsWith(start), "The kept start should be the text's start")
        assertTrue(original.endsWith(end), "The kept end should be the text's end")
        assertTrue(start.length in (MAX_TEXT_PAGE_BYTES * 2 / 3 - 200)..(MAX_TEXT_PAGE_BYTES * 2 / 3), "The start should be about two thirds of a page, but was ${start.length}")
        assertTrue(start.length - 2 * end.length in -2..2, "The end should be half the start, but was ${end.length} against ${start.length}")
        assertEquals(original.length.toLong() - start.length - end.length to original.length.toLong(), counts)
    }

    @Test
    fun `a single line longer than the page is cut`() {
        val line = "a".repeat(MAX_TEXT_PAGE_BYTES) + "b".repeat(MAX_TEXT_PAGE_BYTES)

        val blocks = collect(line)
        val (start, end, counts) = split(blocks)

        assertTrue(blocks.text().utf8Size() <= MAX_TEXT_PAGE_BYTES, "The result should fit a page, but was ${blocks.text().utf8Size()} bytes")
        assertTrue(start.all { it == 'a' } && end.all { it == 'b' }, "The line's start and end should be kept")
        assertEquals(line.length.toLong() - start.length - end.length, counts.first)
    }

    @Test
    fun `text of multi-byte characters is cut by its bytes`() {
        // Each character is three bytes of UTF-8, so a page holds a third as many of them as of ASCII.
        val text = "語".repeat(MAX_TEXT_PAGE_BYTES)

        val blocks = collect(*text.chunked(1_001).toTypedArray())
        val (start, end, counts) = split(blocks)

        assertTrue(blocks.text().utf8Size() <= MAX_TEXT_PAGE_BYTES, "The result should fit a page, but was ${blocks.text().utf8Size()} bytes")
        assertTrue(start.utf8Size() > MAX_TEXT_PAGE_BYTES / 2, "The start should be about two thirds of a page, but was ${start.utf8Size()} bytes")
        assertEquals(text.length.toLong() - start.length - end.length, counts.first)
    }

    @Test
    fun `an image amid text that is left out is kept beside the note`() {
        val early = ImageContent("ZWFybHk=", "image/png")
        val amid = ImageContent("YW1pZA==", "image/png")

        val blocks = collect("s".repeat(100), early, "m".repeat(50_000), amid, "e".repeat(50_000))

        assertEquals(early, blocks[1], "An image in the kept start should stay where it arrived")
        val amidIndex = blocks.indexOf(amid)
        assertTrue(amidIndex > 0, "The image amid left-out text should be kept: $blocks")
        assertTrue(note.containsMatchIn((blocks[amidIndex - 1] as TextContent).text!!), "The image should follow the note")
        assertTrue((blocks.last() as TextContent).text!!.all { it == 'e' }, "The kept end should follow the image")
    }

    @Test
    fun `a cut never splits a character stored as two halves`() {
        // Each emoji is two UTF-16 units; the prefixes shift where the cuts fall against them.
        for (prefix in listOf("", "x")) {
            for (suffix in listOf("", "y")) {
                val text = prefix + "😀".repeat(MAX_TEXT_PAGE_BYTES) + suffix

                // In pieces, so the end is also trimmed while the text arrives.
                val (start, end, counts) = split(collect(*text.chunked(1_001).toTypedArray()))

                assertEquals(prefix, start.replace("😀", ""), "The kept start should hold only whole emoji after '$prefix'")
                assertEquals(suffix, end.replace("😀", ""), "The kept end should hold only whole emoji before '$suffix'")
                assertEquals(text.length.toLong() - start.length - end.length, counts.first)
            }
        }
    }

    @Test
    fun `a value after long output is in the kept end`() {
        val output = List(1_000) { "STDOUT: " + "o".repeat(500) + "\n" }

        val (_, end, _) = split(collect(*output.toTypedArray(), "42", "\n\nRuntime Error: boom\n"))

        assertTrue(end.endsWith("42\n\nRuntime Error: boom\n"), "The value and error should arrive: ${end.takeLast(100)}")
    }
}
