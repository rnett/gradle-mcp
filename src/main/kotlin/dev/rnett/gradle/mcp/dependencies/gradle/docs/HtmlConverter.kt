package dev.rnett.gradle.mcp.dependencies.gradle.docs

import dev.rnett.gradle.mcp.DocsKind
import org.jsoup.Jsoup
import org.jsoup.nodes.Comment
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Converts a docs page to Markdown, first tidying each Gradle release's HTML into one shape, so section anchors, code languages
 * and the site's chrome come out the same whichever release wrote it (`design/research/gradle-docs-html.md`).
 */
class HtmlConverter(private val markdownService: MarkdownService) {
    fun convert(html: String, kind: DocsKind): String {
        val doc = Jsoup.parse(html)
        val root = when (kind) {
            DocsKind.USERGUIDE, DocsKind.SAMPLES -> {
                val r = doc.selectFirst("main.main-content") ?: doc.selectFirst("main") ?: doc.body()
                r.select("nav.docs-navigation").remove()
                r.select(".docs-sidebar").remove()
                r.select(".secondary-navigation").remove()
                r.select(".page-steps").remove()
                r
            }

            DocsKind.DSL -> {
                val r = doc.selectFirst("main.main-content") ?: doc.selectFirst("main") ?: doc.body()
                r.select("nav.docs-navigation").remove()
                r.select(".sidebar").remove()
                r.select(".breadcrumbs").remove()
                r
            }

            DocsKind.KOTLIN_DSL -> {
                val r = doc.selectFirst("div#content") ?: doc.selectFirst("main") ?: doc.body()
                r.select(".breadcrumbs").remove()
                r.select(".footer").remove()
                r.select(".navigation-wrapper").remove()
                r
            }

            DocsKind.JAVADOC -> doc.selectFirst("main[role=main]") ?: doc.selectFirst("main") ?: doc.body()

            DocsKind.RELEASE_NOTES -> {
                val r = doc.selectFirst("div.container") ?: doc.selectFirst("main") ?: doc.body()
                r.select(".navigation").remove()
                r
            }
        }

        // General cleanup for all kinds
        root.select("script, style, link, meta, wbr, noscript").remove()
        root.select(".edit-link").remove()
        // The site footer sits inside the content in some releases; javadoc before 8.8 has no <main>, so its navigation bars are in the root.
        root.select("footer, .topNav, .subNav, .fixedNav, .bottomNav, .navPadding, .skipNav, .copy-popup-wrapper").remove()

        normalizeCodeLanguages(root)
        listTablesHoldingCode(root)
        unwrapListsHoldingHeadings(root)
        attachAnchorsToHeadings(root)
        removeStrayAnchors(root)

        return markdownService.convertHtml(root.html())
    }

    /** Flexmark takes a fence's language only from `<code>`'s class, verbatim apart from a leading `language-`. */
    private fun normalizeCodeLanguages(root: Element) {
        for (code in root.select("pre > code")) {
            val language = code.attr("data-lang").ifBlank { null }
                ?: code.classNames().firstNotNullOfOrNull { LANGUAGE_CLASS.matchEntire(it)?.groupValues?.get(1) }
                ?: continue
            code.clearAttributes()
            code.attr("class", "language-$language")
        }
    }

    /** A Markdown table cell is one line, so flexmark flattens a code block in one into its row, fences and all; such a table becomes a list of its rows, each cell under its column's header. */
    private fun listTablesHoldingCode(root: Element) {
        for (table in root.select("table:has(pre)")) {
            val headers = table.select("thead th").map { it.text() }
            val list = Element("ul")
            for (row in table.select("tr").filter { it.parent()?.tagName() != "thead" && it.closest("table") == table }) {
                val item = list.appendElement("li")
                row.children().forEachIndexed { column, cell ->
                    headers.getOrNull(column)?.takeIf { it.isNotBlank() }?.let { item.appendElement("p").appendElement("strong").text(it) }
                    item.appendChildren(cell.childNodes().toList())
                }
            }
            table.replaceWith(list)
        }
    }

    /** Flexmark indents a heading inside a list item, so it's no longer a heading; javadoc lays out every member that way. */
    private fun unwrapListsHoldingHeadings(root: Element) {
        val lists = root.select("ul, ol").filter { list ->
            list.children().any { it.tagName() == "li" && it.selectFirst(HEADINGS) != null }
        }
        for (list in lists) {
            list.children().filter { it.tagName() == "li" }.forEach { it.unwrap() }
            list.unwrap()
        }
    }

    /** Flexmark writes a heading's own `id` as ` {#id}`, the form fragments resolve by; an anchor in or before the heading it mangles or drops. */
    private fun attachAnchorsToHeadings(root: Element) {
        for (heading in root.select(HEADINGS)) {
            for (anchor in heading.select("a")) {
                val anchorId = anchor.anchorId()
                if (anchorId != null && heading.id().isEmpty()) heading.id(anchorId)
                when {
                    anchor.isEmptyAnchor() -> anchor.remove()
                    anchor.hasAttr("href") -> anchor.removeAttr("id").removeAttr("name")
                    anchorId != null -> anchor.unwrap()
                }
            }

            val before = heading.previousNonBlankSibling() as? Element ?: continue
            val anchorId = before.anchorId()
            if (before.tagName() == "a" && anchorId != null && before.isEmptyAnchor()) {
                if (heading.id().isEmpty()) heading.id(anchorId)
                before.remove()
            }
        }
    }

    /** An empty anchor attached to no heading, or a table row's id (javadoc's summary rows have them for its scripts), would come out as a bare `{#id}` line. */
    private fun removeStrayAnchors(root: Element) {
        root.select("a[id], a[name]").filter { it.isEmptyAnchor() }.forEach { it.remove() }
        root.select("tr[id]").removeAttr("id")
    }

    private fun Element.anchorId(): String? = id().ifEmpty { attr("name") }.ifEmpty { null }

    private fun Element.isEmptyAnchor(): Boolean = children().isEmpty() && text().isBlank()

    private fun Element.previousNonBlankSibling(): Node? {
        var node = previousSibling()
        while (node is Comment || (node is TextNode && node.isBlank)) {
            node = node.previousSibling()
        }
        return node
    }

    private companion object {
        const val HEADINGS = "h1, h2, h3, h4, h5, h6"
        val LANGUAGE_CLASS = Regex("(?:language|lang)-(.+)")
    }
}
