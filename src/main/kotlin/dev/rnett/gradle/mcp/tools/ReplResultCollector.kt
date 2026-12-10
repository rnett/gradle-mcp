package dev.rnett.gradle.mcp.tools

import io.modelcontextprotocol.kotlin.sdk.types.ContentBlock
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.TextContent

/**
 * Collects what a REPL `run` returns, keeping its text within [MAX_TEXT_PAGE_BYTES] of UTF-8. Text past that is cut to the first two thirds
 * of a page and the last third, with a note between saying how much was left out, so it holds about a page however much a snippet prints.
 * Images are never cut: one that arrives in text that ends up past the kept start goes at the cut, after the note.
 */
internal class ReplResultCollector {
    private val headBytes: Int
    private val tailBytes: Int

    init {
        // The longest note a result can carry, so the kept text and the note fit in a page whatever the counts are.
        val kept = MAX_TEXT_PAGE_BYTES - cutNote(Long.MAX_VALUE, Long.MAX_VALUE).utf8Size()
        headBytes = kept * 2 / 3
        tailBytes = kept - headBytes
    }

    // Until the cut, all the text; after it, the kept start.
    private val head = StringBuilder()
    private var headSize = 0

    // Each image in the kept start, with the length of the text before it.
    private val images = mutableListOf<Pair<Int, ImageContent>>()

    // After the cut: the latest text, trimmed to the last third as it grows, and the images that arrived past the kept start.
    private var tail: StringBuilder? = null
    private val cutImages = mutableListOf<ImageContent>()

    private var total = 0L

    fun addText(text: String) {
        total += text.length
        val tail = tail
        if (tail == null) {
            head.append(text)
            headSize += text.utf8Size()
            if (headSize > MAX_TEXT_PAGE_BYTES) cut()
        } else {
            tail.append(text)
            // Trimming only once it doubles keeps the copying linear in what arrives; a char is at least a byte, so this bounds its bytes too.
            if (tail.length > 2 * tailBytes) tail.keepLast(tailBytes)
        }
    }

    fun addImage(image: ImageContent) {
        if (tail == null) images += head.length to image else cutImages += image
    }

    private fun cut() {
        val at = head.charsWithin(headBytes)
        tail = StringBuilder().append(head, at, head.length).apply { if (length > 2 * tailBytes) keepLast(tailBytes) }
        head.setLength(at)
        // A single chunk far longer than the page grew the buffer; shortening it doesn't give the room back.
        head.trimToSize()
        val (kept, atCut) = images.partition { (offset, _) -> offset < at }
        images.clear()
        images += kept
        cutImages += atCut.map { it.second }
    }

    fun build(): List<ContentBlock> {
        val blocks = mutableListOf<ContentBlock>()
        var from = 0
        for ((offset, image) in images) {
            if (offset > from) blocks += TextContent(head.substring(from, offset))
            blocks += image
            from = offset
        }

        val tail = tail
        if (tail == null) {
            if (head.length > from) blocks += TextContent(head.substring(from))
            return blocks
        }

        tail.keepLast(tailBytes)
        val atCut = head.substring(from) + cutNote(total - head.length - tail.length, total)
        if (cutImages.isEmpty()) {
            blocks += TextContent(atCut + tail)
        } else {
            blocks += TextContent(atCut)
            blocks += cutImages
            if (tail.isNotEmpty()) blocks += TextContent(tail.toString())
        }
        return blocks
    }
}

/** How many leading chars fit in [bytes] of UTF-8, never ending between the two halves of a surrogate pair, such as an emoji. */
private fun CharSequence.charsWithin(bytes: Int): Int {
    var size = 0
    var end = 0
    while (end < length) {
        size += this[end].utf8Size()
        if (size > bytes) break
        end++
    }
    return if (end in 1 until length && this[end - 1].isHighSurrogate()) end - 1 else end
}

/**
 * Keeps the trailing chars that fit in [bytes] of UTF-8, not starting on the second half of a surrogate pair,
 * and gives back the room the longer text took.
 */
private fun StringBuilder.keepLast(bytes: Int) {
    var size = 0
    var from = length
    while (from > 0) {
        size += this[from - 1].utf8Size()
        if (size > bytes) break
        from--
    }
    if (from == 0) return
    deleteRange(0, if (from < length && this[from].isLowSurrogate()) from + 1 else from)
    trimToSize()
}

private fun cutNote(leftOut: Long, total: Long) =
    "\n[Cut here: $leftOut of this result's $total characters were left out, and the server kept none of them. " +
        "To get at them, run a snippet that prints part of a value you kept in a variable, filters it, or writes it to a file.]\n"
