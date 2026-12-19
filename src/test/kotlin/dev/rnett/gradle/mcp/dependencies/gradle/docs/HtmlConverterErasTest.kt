package dev.rnett.gradle.mcp.dependencies.gradle.docs

import dev.rnett.gradle.mcp.DocsKind
import dev.rnett.gradle.mcp.GradleMcpEnvironment
import dev.rnett.gradle.mcp.GradleVersionService
import dev.rnett.gradle.mcp.PRINTLN
import dev.rnett.gradle.mcp.ProgressReporter
import io.ktor.client.HttpClient
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.jsoup.nodes.Comment
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.io.File
import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Trimmed real pages from each release's docs archive, one per era where Gradle's HTML differs (`design/research/gradle-docs-html.md`).
 */
class HtmlConverterErasTest {

    private val converter = HtmlConverter(DefaultMarkdownService())
    private val fixturesDir = File("src/test/resources/docs-html-eras")

    @ParameterizedTest
    @CsvSource(
        "userguide-6.1.1.html, USERGUIDE",
        "userguide-7.2.html, USERGUIDE",
        "userguide-8.10.html, USERGUIDE",
        "userguide-9.0.0.html, USERGUIDE",
        "userguide-9.9.4.html, USERGUIDE",
        "dsl-6.1.1.html, DSL",
        "dsl-8.10.html, DSL",
        "release-notes-8.10.html, RELEASE_NOTES",
        "release-notes-9.9.4.html, RELEASE_NOTES",
        "javadoc-6.1.1.html, JAVADOC",
        "javadoc-8.10.html, JAVADOC",
        "javadoc-9.9.4.html, JAVADOC",
        "kotlin-dsl-9.9.4.html, KOTLIN_DSL",
    )
    fun `every era converts faithfully`(fixture: String, kind: DocsKind) = runTest {
        val html = File(fixturesDir, fixture).readText()
        val markdown = converter.convert(html, kind)
        val doc = Jsoup.parse(html)
        val content = doc.select(HEADINGS + ", pre > code").filter { it.parents().none { p -> p.tagName() in CHROME_TAGS } }

        val headingAnchors = content.filter { it.tagName() in HEADING_TAGS }.mapNotNull { heading -> heading.anchorId()?.let { it to heading.text() } }
        assertTrue(headingAnchors.isNotEmpty() || kind == DocsKind.KOTLIN_DSL, "$fixture should have heading anchors to check")
        withPage(markdown) { read ->
            for ((anchor, title) in headingAnchors) {
                val section = read("page.md#$anchor")
                val sectionTitle = Regex("^# Section: .*? \\((.*)\\)$", RegexOption.MULTILINE).find(section)?.groupValues?.get(1)
                    ?: error("$fixture: #$anchor read no section:\n$section")
                assertEquals(plain(title), plain(sectionTitle), "$fixture: #$anchor should read its own heading")
            }
        }

        val expectedLanguages = content.filter { it.tagName() == "code" }.mapNotNull { it.language() }
        assertTrue(expectedLanguages.isNotEmpty() || kind in setOf(DocsKind.DSL, DocsKind.JAVADOC), "$fixture should have code languages to check")
        assertEquals(expectedLanguages, fenceLanguages(markdown).filter { it.isNotEmpty() }, "$fixture: each named language should be its fence's")

        for (chrome in listOf("Subscribe", "Skip navigation links", "Link copied to clipboard", "JavaScript is disabled")) {
            assertFalse(markdown.contains(chrome), "$fixture: chrome text \"$chrome\" survived:\n$markdown")
        }
        assertFalse(Regex("(?m)^\\s*\\{#[^}]*}\\s*$").containsMatchIn(markdown), "$fixture: a bare {#id} line survived:\n$markdown")
    }

    private suspend fun withPage(markdown: String, block: suspend (read: suspend (String) -> String) -> Unit) {
        val tempDir = Files.createTempDirectory("gradle-mcp-test-docs-eras")
        try {
            val version = "9.4.0"
            markIndexed(tempDir, version)
            val convertedDir = tempDir.resolve("cache/reading_gradle_docs/$version/converted")
            Files.createDirectories(convertedDir)
            convertedDir.resolve("page.md").writeText(markdown)
            val indexer = mockk<GradleDocsIndexService>()
            coEvery { with(any<ProgressReporter>()) { indexer.ensureIndexed(version) } } returns Unit
            val versionService = mockk<GradleVersionService>()
            coEvery { versionService.resolveVersion(any()) } returns version
            val service = DefaultGradleDocsService(mockk<HttpClient>(), indexer, GradleMcpEnvironment(tempDir), versionService)
            block { path ->
                val page = with(ProgressReporter.PRINTLN) { service.getDocsPageContent(path, version) }
                (page as DocsPageContent.Markdown).content
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    /** The anchor a link to this heading carries, by the forms Gradle's HTML has used. */
    private fun Element.anchorId(): String? {
        id().ifEmpty { null }?.let { return it }
        select("a[id], a[name]").firstOrNull()?.let { return it.id().ifEmpty { it.attr("name") } }
        var before = previousSibling()
        while (before is Comment || (before is TextNode && before.isBlank)) before = before.previousSibling()
        if (before is Element && before.tagName() == "a" && before.text().isBlank() && before.children().isEmpty()) {
            before.id().ifEmpty { before.attr("name") }.ifEmpty { null }?.let { return it }
        }
        val parent = parent()
        if (parent != null && parent.tagName() == "section" && parent.firstElementChild() == this) return parent.id().ifEmpty { null }
        return null
    }

    private fun Element.language(): String? = attr("data-lang").ifBlank { null }
        ?: classNames().firstNotNullOfOrNull { Regex("(?:language|lang)-(.+)").matchEntire(it)?.groupValues?.get(1) }

    private fun fenceLanguages(markdown: String): List<String> {
        val languages = mutableListOf<String>()
        var inFence = false
        for (line in markdown.lines()) {
            val fence = Regex("^\\s*```(.*)$").matchEntire(line) ?: continue
            if (!inFence) languages += fence.groupValues[1].trim()
            inFence = !inFence
        }
        return languages
    }

    /** A heading's words, without Markdown link targets, escapes or punctuation. */
    private fun plain(text: String): String = text.replace(Regex("]\\([^)]*\\)"), "").filter { it.isLetterOrDigit() }

    private companion object {
        val HEADING_TAGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
        val HEADINGS = HEADING_TAGS.joinToString(", ")
        val CHROME_TAGS = setOf("nav", "footer", "header")
    }
}
