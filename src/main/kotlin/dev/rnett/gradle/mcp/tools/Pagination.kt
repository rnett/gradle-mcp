package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.mcp.McpServerComponent
import io.github.smiley4.schemakenerator.core.annotations.Description
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory

private val PAGINATION_LOGGER = LoggerFactory.getLogger("dev.rnett.gradle.mcp.tools.Pagination")
/**
 * Standardized pagination input for MCP tools.
 *
 * Use [offset] to specify the number of items to skip and [limit] to control
 * the maximum number of items returned in a single call.
 */
@Serializable
@Description("Pagination. offset = zero-based start index (default 0); limit = max items/lines to return.")
data class PaginationInput(
    val offset: Int = 0,
    val limit: Int = 20
) {
    init {
        require(offset >= 0) { "Offset must be greater than or equal to 0, but was $offset" }
        require(limit >= 1) { "Limit must be greater than or equal to 1, but was $limit" }
    }

    companion object {
        /**
         * Default pagination for collections (limit 20).
         */
        val DEFAULT_ITEMS = PaginationInput(limit = 20)

        /**
         * Default pagination for text lines (limit 100).
         */
        val DEFAULT_LINES = PaginationInput(limit = 100)

        /**
         * Pagination for reading a whole file or page: every line, within [MAX_TEXT_PAGE_BYTES].
         */
        val ALL_LINES = PaginationInput(limit = Int.MAX_VALUE)
    }
}

/**
 * The unit used for text pagination.
 */
@Serializable
enum class PaginationUnit {
    /**
     * Paginate text by line count. Ideal for source code or structured logs.
     */
    LINES,

    /**
     * Paginate text by raw character count. Ideal for large unstructured documentation.
     */
    CHARACTERS
}

/**
 * Standardized pagination utility for collections.
 *
 * @param items The list of items to paginate.
 * @param pagination The [PaginationInput] defining offset and limit.
 * @param itemName The plural name of the items (e.g., "dependencies") used in metadata.
 * @param total The total number of items available (defaults to [items] size).
 * @param isAlreadyPaged If true, the [items] list is assumed to already be a slice, and further slicing is skipped.
 * @param maxBytes The most UTF-8 bytes the result may take: the page stops before the item that would pass it, and the footer says so, always holding at least one item,
 * and an item longer than that on its own is cut at a line, or within its first line when that alone is too long, with a note ending in [cutHint].
 * [Int.MAX_VALUE] pages by count alone.
 * @param cutHint Appended to the note on a cut item, such as how to narrow the query.
 * @param formatter A function to convert each item to a string representation.
 * @return A string containing the paginated items and LLM-optimized metadata.
 */
fun <T> McpServerComponent.paginate(
    items: List<T>,
    pagination: PaginationInput,
    itemName: String = "items",
    total: Int? = null,
    isAlreadyPaged: Boolean = false,
    hasMore: Boolean? = null,
    maxBytes: Int = MAX_TEXT_PAGE_BYTES,
    cutHint: String = "",
    formatter: (T) -> String = { it.toString() }
): String = try {
    val offset = pagination.offset
    val limit = pagination.limit

    PAGINATION_LOGGER.debug("Paginating {}: offset={}, limit={}, total={}, hasMore={}", itemName, offset, limit, total, hasMore)

    val calculatedTotal = total ?: if (isAlreadyPaged) null else items.size
    val candidates = if (isAlreadyPaged) items else items.drop(offset).take(limit)
    // The footer is longest when it offers a next page and notes the size, so reserving that one keeps any footer within maxBytes.
    val budget = if (maxBytes == Int.MAX_VALUE) maxBytes else maxBytes - paginationFooter(itemName, offset, limit, candidates.size, calculatedTotal, true, true).utf8Size()

    val paged = mutableListOf<String>()
    var bytes = 0
    for (item in candidates) {
        val text = formatter(item)
        val size = text.utf8Size()
        val added = if (paged.isEmpty()) size else size + 1
        if (paged.isNotEmpty() && bytes + added > budget) break
        paged += text
        bytes += added
    }
    if (paged.size == 1 && bytes > budget) {
        val note = "[Cut here: this one is longer than a page on its own, and the rest of it can't be paged to.$cutHint]"
        val lines = paged[0].lines()
        val room = budget - note.utf8Size() - 1
        // An item whose first line alone passes the page keeps the start of that line.
        val kept = takeLinesWithin(lines.asSequence(), room).ifEmpty { listOf(lines[0].substring(0, lines[0].charsWithin(room))) }
        paged[0] = (kept + note).joinToString("\n")
    }
    val end = offset + paged.size

    val content = if (paged.isEmpty() && calculatedTotal != null && calculatedTotal > 0 && offset >= calculatedTotal) {
        "No $itemName found at the requested offset. Total $itemName: $calculatedTotal."
    } else if (paged.isEmpty()) {
        "No $itemName found."
    } else {
        paged.joinToString("\n")
    }

    val cutBySize = paged.size < candidates.size
    val actualHasMore = (hasMore ?: (calculatedTotal != null && end < calculatedTotal)) || cutBySize
    val metadata = paginationFooter(itemName, offset, limit, paged.size, calculatedTotal, actualHasMore, cutBySize)

    "$content$metadata"
} catch (e: Throwable) {
    PAGINATION_LOGGER.error("Error in paginate: ${e.message}", e)
    throw e
}

private fun paginationFooter(
    itemName: String,
    offset: Int,
    limit: Int,
    shown: Int,
    total: Int?,
    hasMore: Boolean,
    cutBySize: Boolean
): String {
    if (!((hasMore || offset > 0) && (offset != 0 || limit != Int.MAX_VALUE))) return ""
    val end = offset + shown
    val suffix = if (!hasMore) " (End of list)" else ""
    val totalSuffix = if (total != null) " of $total" else ""
    return """

---
Pagination: Showing $itemName ${offset + 1} to $end$totalSuffix$suffix.
${if (cutBySize) "$PAGE_SIZE_NOTE\n" else ""}${if (hasMore) "To see more results, use: `offset=$end`, `limit=$limit`.\n" else ""}---
""".trimIndent()
}

/** Said in a footer when a page stopped short of its `limit` to keep the result under [MAX_RESULT_BYTES]. */
internal const val PAGE_SIZE_NOTE = "This page ended early to stay under 10 KB."

/**
 * The most UTF-8 bytes a whole paged result may take. Antigravity moves a result past 10 KB to a file and pi cuts one past 20,480 bytes,
 * and Antigravity doesn't say how it counts a KB, so this stays under 10 KB on any reading (see `design/research/mcp-clients.md`).
 */
private const val MAX_RESULT_BYTES = 10_000

/**
 * Room in a result for the pagination footer and the longest header a tool puts around a page,
 * such as `read_dependency_sources`' sources root, notes, file path and code fence.
 */
private const val PAGE_FRAME_BYTES = 1_000

/** The most UTF-8 bytes a page's body may hold, leaving room for the footer and header around it within [MAX_RESULT_BYTES]. */
const val MAX_TEXT_PAGE_BYTES = MAX_RESULT_BYTES - PAGE_FRAME_BYTES

/** How many bytes this text takes in UTF-8. Each half of a surrogate pair counts 2, so a pair counts its 4. */
fun CharSequence.utf8Size(): Int {
    var bytes = 0
    for (i in indices) bytes += this[i].utf8Size()
    return bytes
}

internal fun Char.utf8Size(): Int = when {
    code < 0x80 -> 1
    code < 0x800 || isSurrogate() -> 2
    else -> 3
}

/** How many leading chars fit in [bytes] of UTF-8, never ending between the two halves of a surrogate pair, such as an emoji. */
internal fun CharSequence.charsWithin(bytes: Int): Int {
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
 * The start of a [line] longer than a page, with a note after it saying it was cut and ending in [cutHint],
 * the two together within [maxBytes] of UTF-8.
 */
internal fun cutLine(line: String, maxBytes: Int, cutHint: String = ""): String {
    val note = "[Cut here: this line is ${line.length} characters, longer than a page, and the rest of it can't be paged to.$cutHint]"
    return line.substring(0, line.charsWithin(maxBytes - note.utf8Size() - 1)) + "\n" + note
}

/**
 * A page of [text]'s lines and its pagination footer, kept apart so a caller can close a code fence between them.
 */
data class TextPage(val window: String, val footer: String) {
    override fun toString(): String = window + footer
}

/**
 * Pages [text] by whole lines: from [PaginationInput.offset], up to [PaginationInput.limit] lines,
 * stopping before the window passes [MAX_TEXT_PAGE_BYTES] bytes. A first line longer than that on its own is cut, with a note ending in [cutHint].
 * When the byte budget cuts a window, the footer says so, and when its limit is [Int.MAX_VALUE] suggests the number of lines shown as the next limit.
 */
fun pageLines(text: String, pagination: PaginationInput, cutHint: String = ""): TextPage {
    val offset = pagination.offset
    val limit = pagination.limit
    val lines = text.lines()
    val total = lines.size

    val window = takeLinesWithin(lines.asSequence().drop(offset).take(limit), MAX_TEXT_PAGE_BYTES)
        .ifEmpty { listOfNotNull(lines.getOrNull(offset)?.let { cutLine(it, MAX_TEXT_PAGE_BYTES, cutHint) }) }

    val end = offset + window.size
    val hasMore = end < total
    val cutByBudget = hasMore && window.size < limit
    val footerLimit = if (cutByBudget && limit == Int.MAX_VALUE) window.size else limit

    val content = when {
        window.isEmpty() && total > 0 && offset >= total -> "No lines found at the requested offset. Total lines: $total."
        window.isEmpty() -> "No lines found."
        else -> window.joinToString("\n")
    }
    return TextPage(content, paginationFooter("lines", offset, footerLimit, window.size, total, hasMore, cutByBudget))
}

/** The leading [lines] that, joined by newlines, fit in [maxBytes] bytes of UTF-8; none when the first alone passes it. */
internal fun takeLinesWithin(lines: Sequence<String>, maxBytes: Int): List<String> {
    val window = mutableListOf<String>()
    var bytes = 0
    for (line in lines) {
        val size = line.utf8Size()
        val added = if (window.isEmpty()) size else size + 1
        if (bytes + added > maxBytes) break
        window += line
        bytes += added
    }
    return window
}

/**
 * Standardized pagination utility for raw text.
 *
 * @param text The full text to paginate.
 * @param pagination The [PaginationInput] defining offset and limit.
 * @param unit The [PaginationUnit] (lines or characters) to use for slicing.
 * @return A string containing the paginated text segment and LLM-optimized metadata.
 */
fun McpServerComponent.paginateText(
    text: String,
    pagination: PaginationInput,
    unit: PaginationUnit = PaginationUnit.LINES
): String = try {
    val offset = pagination.offset
    val limit = pagination.limit

    PAGINATION_LOGGER.debug("Paginating text by {}: offset={}, limit={}, length={}", unit, offset, limit, text.length)

    when (unit) {
        PaginationUnit.LINES -> pageLines(text, pagination).toString()

        PaginationUnit.CHARACTERS -> {
            val total = text.length
            val start = offset.coerceAtMost(total)
            val end = (offset + limit).coerceAtMost(total)

            val paged = if (start < total) text.substring(start, end) else ""

            val hasMore = end < total
            val metadata = if (total > 0 && (hasMore || offset > 0) && (offset != 0 || limit != Int.MAX_VALUE)) {
                val suffix = if (!hasMore) " (End of text)" else ""
                """

---
Pagination: Showing characters ${start + 1} to $end of $total$suffix.
${if (hasMore) "To see more results, use: `offset=$end`, `limit=$limit`.\n" else ""}---
""".trimIndent()
            } else ""

            "$paged$metadata"
        }

        else -> throw IllegalArgumentException("Unsupported pagination unit: $unit")
    }
} catch (e: Throwable) {
    PAGINATION_LOGGER.error("Error in paginateText: ${e.message}", e)
    throw e
}

