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
         * Pagination for reading a whole file or page: every line, within [MAX_TEXT_PAGE_CHARS].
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
 * @param maxChars The most characters the result may hold: the page stops before the item that would pass it, always holding at least one item,
 * and an item longer than that on its own is cut at a line, with a note ending in [cutHint].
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
    maxChars: Int = Int.MAX_VALUE,
    cutHint: String = "",
    formatter: (T) -> String = { it.toString() }
): String = try {
    val offset = pagination.offset
    val limit = pagination.limit

    PAGINATION_LOGGER.debug("Paginating {}: offset={}, limit={}, total={}, hasMore={}", itemName, offset, limit, total, hasMore)

    val calculatedTotal = total ?: if (isAlreadyPaged) null else items.size
    val candidates = if (isAlreadyPaged) items else items.drop(offset).take(limit)
    // The footer is longest when it offers a next page, so reserving that one keeps any footer within maxChars.
    val budget = if (maxChars == Int.MAX_VALUE) maxChars else maxChars - paginationFooter(itemName, offset, limit, candidates.size, calculatedTotal, true).length

    val paged = mutableListOf<String>()
    var chars = 0
    for (item in candidates) {
        val text = formatter(item)
        val added = if (paged.isEmpty()) text.length else text.length + 1
        if (paged.isNotEmpty() && chars + added > budget) break
        paged += text
        chars += added
    }
    if (paged.size == 1 && chars > budget) {
        val note = "[Cut here: this one is longer than a page on its own, and the rest of it can't be paged to.$cutHint]"
        paged[0] = (takeLinesWithin(paged[0].lineSequence(), budget - note.length - 1) + note).joinToString("\n")
    }
    val end = offset + paged.size

    val content = if (paged.isEmpty() && calculatedTotal != null && calculatedTotal > 0 && offset >= calculatedTotal) {
        "No $itemName found at the requested offset. Total $itemName: $calculatedTotal."
    } else if (paged.isEmpty()) {
        "No $itemName found."
    } else {
        paged.joinToString("\n")
    }

    val actualHasMore = (hasMore ?: (calculatedTotal != null && end < calculatedTotal)) || paged.size < candidates.size
    val metadata = paginationFooter(itemName, offset, limit, paged.size, calculatedTotal, actualHasMore)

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
    hasMore: Boolean
): String {
    if (!((hasMore || offset > 0) && (offset != 0 || limit != Int.MAX_VALUE))) return ""
    val end = offset + shown
    val suffix = if (!hasMore) " (End of list)" else ""
    val totalSuffix = if (total != null) " of $total" else ""
    return """

---
Pagination: Showing $itemName ${offset + 1} to $end$totalSuffix$suffix.
${if (hasMore) "To see more results, use: `offset=$end`, `limit=$limit`.\n" else ""}---
""".trimIndent()
}

/**
 * The most characters a page of lines may hold. Every MCP client we know of takes 30,000 characters
 * without truncating the result or moving it to a file (see `design/research/mcp-clients.md`).
 */
const val MAX_TEXT_PAGE_CHARS = 30_000

/**
 * A page of [text]'s lines and its pagination footer, kept apart so a caller can close a code fence between them.
 */
data class TextPage(val window: String, val footer: String) {
    override fun toString(): String = window + footer
}

/**
 * Pages [text] by whole lines: from [PaginationInput.offset], up to [PaginationInput.limit] lines,
 * stopping before the window passes [MAX_TEXT_PAGE_CHARS] characters but always holding at least one line.
 * When the character budget cuts a window whose limit is [Int.MAX_VALUE], the footer suggests the number of lines shown as the next limit.
 */
fun pageLines(text: String, pagination: PaginationInput): TextPage {
    val offset = pagination.offset
    val limit = pagination.limit
    val lines = text.lines()
    val total = lines.size

    val window = takeLinesWithin(lines.asSequence().drop(offset).take(limit), MAX_TEXT_PAGE_CHARS)

    val end = offset + window.size
    val hasMore = end < total
    val cutByBudget = hasMore && window.size < limit
    val footerLimit = if (cutByBudget && limit == Int.MAX_VALUE) window.size else limit

    val content = when {
        window.isEmpty() && total > 0 && offset >= total -> "No lines found at the requested offset. Total lines: $total."
        window.isEmpty() -> "No lines found."
        else -> window.joinToString("\n")
    }
    return TextPage(content, paginationFooter("lines", offset, footerLimit, window.size, total, hasMore))
}

/** The leading [lines] that, joined by newlines, fit in [maxChars] characters; always at least one line. */
private fun takeLinesWithin(lines: Sequence<String>, maxChars: Int): List<String> {
    val window = mutableListOf<String>()
    var chars = 0
    for (line in lines) {
        val added = if (window.isEmpty()) line.length else line.length + 1
        if (window.isNotEmpty() && chars + added > maxChars) break
        window += line
        chars += added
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

