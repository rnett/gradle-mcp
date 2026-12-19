package dev.rnett.gradle.mcp.dependencies.gradle.docs

import dev.rnett.gradle.mcp.DocsKind
import dev.rnett.gradle.mcp.SnapshotHarness
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertContains

class HtmlConverterTest {

    private val markdownService = DefaultMarkdownService()
    private val htmlConverter = HtmlConverter(markdownService)
    private val testResourcesDir = File("src/test/resources/docs-html-samples")
    private val expectedDir = File("src/test/resources/docs-md-expected")
    private val harness = SnapshotHarness(testResourcesDir, expectedDir)

    private fun readSample(path: String): String {
        return File(testResourcesDir, path).readText()
    }

    fun `test snapshot`(relPath: String, kind: DocsKind) {
        val html = readSample(relPath)
        val actual = htmlConverter.convert(html, kind)
        harness.assertSnapshot(relPath.replace(".html", ".md.txt"), actual)
    }

    @Test
    fun `userguide snapshot`() {
        `test snapshot`("userguide/command_line_interface.html", DocsKind.USERGUIDE)
    }

    @Test
    fun `dsl snapshot`() {
        `test snapshot`("dsl/org.gradle.api.Project.html", DocsKind.DSL)
    }

    @Test
    fun `kotlin dsl snapshot`() {
        `test snapshot`("kotlin-dsl/gradle/org.gradle/-build-adapter/index.html", DocsKind.KOTLIN_DSL)
    }

    @Test
    fun `javadoc snapshot`() {
        `test snapshot`("javadoc/org/gradle/api/Project.html", DocsKind.JAVADOC)
    }

    @Test
    fun `javadoc index snapshot`() {
        `test snapshot`("javadoc/allclasses-index.html", DocsKind.JAVADOC)
    }

    @Test
    fun `sample snapshot`() {
        `test snapshot`("samples/sample_building_java_applications.html", DocsKind.SAMPLES)
    }

    @Test
    fun `a table holding code blocks becomes a list of its rows`() {
        val html = File("src/test/resources/docs-html-eras/userguide-9.9.4.html").readText()
        val markdown = htmlConverter.convert(html, DocsKind.USERGUIDE)

        assertContains(markdown, "* **Before (deprecated)**")
        assertContains(markdown, "**After (recommended)**")
        assertContains(markdown, "  ```kotlin\n  val myProp: Provider<String> =\n      providers.gradleProperty(\"myProp\")\n  ```")
        assertContains(markdown, "| Legacy name ", message = "a table without code should stay a table")
    }

    @Test
    fun `release notes snapshot`() {
        `test snapshot`("release-notes.html", DocsKind.RELEASE_NOTES)
    }
}
