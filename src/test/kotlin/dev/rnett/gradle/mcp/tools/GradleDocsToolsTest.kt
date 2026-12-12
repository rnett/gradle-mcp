package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.dependencies.gradle.docs.DocsPageContent
import dev.rnett.gradle.mcp.dependencies.gradle.docs.DocsSearchResponse
import dev.rnett.gradle.mcp.dependencies.gradle.docs.DocsSearchResult
import dev.rnett.gradle.mcp.dependencies.gradle.docs.DocsSectionSummary
import dev.rnett.gradle.mcp.dependencies.gradle.docs.GradleDocsService
import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import io.mockk.coEvery
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GradleDocsToolsTest : BaseMcpServerTest() {

    val mockDocsService: GradleDocsService get() = server.koin.get()

    private val versionLine = "Gradle 9.4.0 docs.\n\n"

    private suspend fun call(build: JsonObjectBuilder.() -> Unit): CallToolResult =
        server.client.callTool(
            ToolNames.GRADLE_DOCS, buildJsonObject {
                put("version", "9.4.0")
                build()
            }
        ) as CallToolResult

    private fun CallToolResult.text(): String = (content.first() as TextContent).text

    @Test
    fun `gradle_docs returns content for path after the version line`() = runTest {
        coEvery {
            with(any<dev.rnett.gradle.mcp.ProgressReporter>()) {
                mockDocsService.getDocsPageContent("test.md", "9.4.0")
            }
        } returns DocsPageContent.Markdown("# Test Content")

        assertEquals("$versionLine# Test Content", call { put("path", "test.md") }.text())
    }

    private fun numberedLines(count: Int): String =
        (1..count).joinToString("\n") { "line $it ".padEnd(40, 'x') }

    private suspend fun readPage(path: String, content: String, offset: Int? = null, limit: Int? = null): String {
        coEvery {
            with(any<dev.rnett.gradle.mcp.ProgressReporter>()) {
                mockDocsService.getDocsPageContent(path, any())
            }
        } returns DocsPageContent.Markdown(content)

        val text = call {
            put("path", path)
            if (offset != null || limit != null) {
                put("pagination", buildJsonObject {
                    if (offset != null) put("offset", offset)
                    if (limit != null) put("limit", limit)
                })
            }
        }.text()
        assertTrue(text.startsWith(versionLine), text.take(100))
        return text
    }

    @Test
    fun `gradle_docs returns a short page whole with no footer`() = runTest {
        val content = numberedLines(150)
        assertEquals(versionLine + content, readPage("userguide/short.md", content))
    }

    @Test
    fun `gradle_docs cuts a long page at a line boundary within the budget`() = runTest {
        val content = numberedLines(2000)
        val text = readPage("javadoc/index-all.md", content)

        assertTrue(text.utf8Size() < 10_000, "The result should stay under 10,000 bytes, was ${text.utf8Size()}")
        val window = text.removePrefix(versionLine).substringBefore("\n---\nPagination:")
        val shown = window.lines()
        assertEquals(content.lines().take(shown.size), shown)
        assertTrue(text.contains("Showing lines 1 to ${shown.size} of 2000."), text.takeLast(300))
        assertTrue(text.contains("`offset=${shown.size}`, `limit=${shown.size}`"), text.takeLast(300))
    }

    @Test
    fun `a full page with the longest version line stays under 10 KB`() = runTest {
        coEvery {
            with(any<dev.rnett.gradle.mcp.ProgressReporter>()) {
                mockDocsService.getDocsPageContent("javadoc/index-all.md", any())
            }
        } returns DocsPageContent.Markdown(numberedLines(2000))

        // No version and no project, with the test server's latest stable the bundled stand-in: the longest line there is.
        val response = server.client.callTool(ToolNames.GRADLE_DOCS, buildJsonObject { put("path", "javadoc/index-all.md") }) as CallToolResult
        val text = response.text()

        assertTrue(text.lines().first().contains("standing in because the latest release couldn't be looked up"), text.take(200))
        assertTrue(text.contains(PAGE_SIZE_NOTE), "The page should fill the size limit: ${text.takeLast(300)}")
        assertTrue(text.utf8Size() < 10_000, "The result should stay under 10,000 bytes, was ${text.utf8Size()}")
    }

    @Test
    fun `gradle_docs pages a long fragment`() = runTest {
        val content = "# Section: big (Big)\n\n" + numberedLines(2000)
        val text = readPage("userguide/page.md#big", content)

        assertTrue(text.utf8Size() < 10_000, "The result should stay under 10,000 bytes, was ${text.utf8Size()}")
        val window = text.removePrefix(versionLine).substringBefore("\n---\nPagination:")
        assertTrue(window.startsWith("# Section: big (Big)"))
        val shown = window.lines().size
        assertTrue(text.contains("`offset=$shown`, `limit=$shown`"), text.takeLast(300))
    }

    @Test
    fun `gradle_docs offset and limit return exactly those page lines`() = runTest {
        val content = numberedLines(2000)
        val text = readPage("javadoc/index-all.md", content, offset = 1200, limit = 60)

        assertEquals(content.lines().subList(1200, 1260), text.removePrefix(versionLine).substringBefore("\n---\nPagination:").lines())
        assertTrue(text.contains("Showing lines 1201 to 1260 of 2000."), text.takeLast(300))
        assertTrue(text.contains("`offset=1260`, `limit=60`"), text.takeLast(300))
    }

    @Test
    fun `gradle_docs passes search pagination to the service and shows its page`() = runTest {
        val results = (2..3).map { i -> DocsSearchResult("title$i", "path$i", "snippet$i", "tag$i") }

        coEvery {
            with(any<dev.rnett.gradle.mcp.ProgressReporter>()) {
                mockDocsService.searchDocs("test", "9.4.0", PaginationInput(offset = 1, limit = 2))
            }
        } returns DocsSearchResponse(results, hasMore = true)

        val text = call {
            put("query", "test")
            put("pagination", buildJsonObject {
                put("offset", 1)
                put("limit", 2)
            })
        }.text()

        assertTrue(text.startsWith(versionLine), text.take(100))
        assertTrue(text.contains("### title2"))
        assertTrue(text.contains("### title3"))
        assertTrue(text.contains("Showing matches 2 to 3."), text.takeLast(300))
        assertTrue(text.contains("`offset=3`, `limit=2`"), text.takeLast(300))
    }

    @Test
    fun `gradle_docs offers the next offset when a search has more than twenty hits`() = runTest {
        val results = (1..20).map { i -> DocsSearchResult("title$i", "path$i", "snippet$i", "tag$i") }

        coEvery {
            with(any<dev.rnett.gradle.mcp.ProgressReporter>()) {
                mockDocsService.searchDocs("cache", "9.4.0", PaginationInput.DEFAULT_ITEMS)
            }
        } returns DocsSearchResponse(results, hasMore = true)

        val text = call { put("query", "cache") }.text()

        assertTrue(text.contains("Showing matches 1 to 20."), text.takeLast(300))
        assertTrue(text.contains("`offset=20`, `limit=20`"), text.takeLast(300))
    }

    @Test
    fun `gradle_docs ends the list on the last page of a search`() = runTest {
        val results = (21..25).map { i -> DocsSearchResult("title$i", "path$i", "snippet$i", "tag$i") }

        coEvery {
            with(any<dev.rnett.gradle.mcp.ProgressReporter>()) {
                mockDocsService.searchDocs("cache", "9.4.0", PaginationInput(offset = 20, limit = 20))
            }
        } returns DocsSearchResponse(results, hasMore = false)

        val text = call {
            put("query", "cache")
            put("pagination", buildJsonObject {
                put("offset", 20)
                put("limit", 20)
            })
        }.text()

        assertTrue(text.contains("### title21"))
        assertTrue(text.contains("Showing matches 21 to 25 (End of list)."), text.takeLast(300))
    }

    @Test
    fun `gradle_docs stops a search with long results under 10 KB and offers the next offset`() = runTest {
        val results = (1..20).map { i ->
            DocsSearchResult("title$i", "path$i", "snippet $i ".padEnd(1_500, 'x'), "tag$i")
        }

        coEvery {
            with(any<dev.rnett.gradle.mcp.ProgressReporter>()) {
                mockDocsService.searchDocs("long", any(), any())
            }
        } returns DocsSearchResponse(results)

        val text = call { put("query", "long") }.text()
        assertTrue(text.utf8Size() < 10_000, "The result should stay under 10,000 bytes, was ${text.utf8Size()}")
        val shown = Regex("""Showing matches 1 to (\d+)\.""").find(text)?.groupValues?.get(1)?.toInt()
        assertTrue(shown != null && shown in 1 until 20, text.takeLast(300))
        assertTrue(text.contains("`offset=$shown`, `limit=20`"), text.takeLast(300))
        assertTrue(text.contains("### title$shown") && !text.contains("### title${shown + 1}\n"), "Only the shown matches should be listed")
    }

    @Test
    fun `gradle_docs supports pagination for summaries`() = runTest {
        val summaries = (1..5).map { i ->
            DocsSectionSummary("tag$i", "Display $i", i)
        }

        coEvery {
            with(any<dev.rnett.gradle.mcp.ProgressReporter>()) {
                mockDocsService.summarizeSections(any())
            }
        } returns summaries

        val text = call {
            put("pagination", buildJsonObject {
                put("offset", 2)
                put("limit", 2)
            })
        }.text()

        assertTrue(text.startsWith(versionLine), text.take(100))
        assertTrue(text.contains("Display 3"))
        assertTrue(text.contains("Display 4"))
        assertTrue(!text.contains("Display 1"))
        assertTrue(text.contains("Showing sections 3 to 4 of 5"))
    }

    @Test
    fun `gradle_docs returns error and sets isError`() = runTest {
        coEvery {
            with(any<dev.rnett.gradle.mcp.ProgressReporter>()) {
                mockDocsService.searchDocs("invalid query", any(), any())
            }
        } returns DocsSearchResponse(emptyList(), error = "Lucene Syntax Error")

        val response = call { put("query", "invalid query") }

        assertEquals(true, response.isError, "isError should be true for search results with errors")
        assertTrue(response.text().contains("Lucene Syntax Error"))
    }
}
