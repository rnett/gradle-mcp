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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GradleDocsToolsTest : BaseMcpServerTest() {

    val mockDocsService: GradleDocsService get() = server.koin.get()

    @Test
    fun `gradle_docs returns content for path`() = runTest {
        val content = DocsPageContent.Markdown("# Test Content")
        coEvery {
            with(any<dev.rnett.gradle.mcp.ProgressReporter>()) {
                mockDocsService.getDocsPageContent("test.md", any())
            }
        } returns content

        val response = server.client.callTool(
            ToolNames.GRADLE_DOCS, buildJsonObject {
                put("path", "test.md")
            }
        ) as CallToolResult

        val text = (response.content.first() as TextContent).text
        assertEquals("# Test Content", text)
    }

    private fun numberedLines(count: Int): String =
        (1..count).joinToString("\n") { "line $it ".padEnd(40, 'x') }

    private suspend fun readPage(path: String, content: String, offset: Int? = null, limit: Int? = null): String {
        coEvery {
            with(any<dev.rnett.gradle.mcp.ProgressReporter>()) {
                mockDocsService.getDocsPageContent(path, any())
            }
        } returns DocsPageContent.Markdown(content)

        val response = server.client.callTool(
            ToolNames.GRADLE_DOCS, buildJsonObject {
                put("path", path)
                if (offset != null || limit != null) {
                    put("pagination", buildJsonObject {
                        if (offset != null) put("offset", offset)
                        if (limit != null) put("limit", limit)
                    })
                }
            }
        ) as CallToolResult
        return (response.content.first() as TextContent).text
    }

    @Test
    fun `gradle_docs returns a short page whole with no footer`() = runTest {
        val content = numberedLines(150)
        assertEquals(content, readPage("userguide/short.md", content))
    }

    @Test
    fun `gradle_docs cuts a long page at a line boundary within the budget`() = runTest {
        val content = numberedLines(2000)
        val text = readPage("javadoc/index-all.md", content)

        assertTrue(text.utf8Size() < 10_000, "The result should stay under 10,000 bytes, was ${text.utf8Size()}")
        val window = text.substringBefore("\n---\nPagination:")
        val shown = window.lines()
        assertEquals(content.lines().take(shown.size), shown)
        assertTrue(text.contains("Showing lines 1 to ${shown.size} of 2000."), text.takeLast(300))
        assertTrue(text.contains("`offset=${shown.size}`, `limit=${shown.size}`"), text.takeLast(300))
    }

    @Test
    fun `gradle_docs pages a long fragment`() = runTest {
        val content = "# Section: big (Big)\n\n" + numberedLines(2000)
        val text = readPage("userguide/page.md#big", content)

        assertTrue(text.utf8Size() < 10_000, "The result should stay under 10,000 bytes, was ${text.utf8Size()}")
        val window = text.substringBefore("\n---\nPagination:")
        assertTrue(window.startsWith("# Section: big (Big)"))
        val shown = window.lines().size
        assertTrue(text.contains("`offset=$shown`, `limit=$shown`"), text.takeLast(300))
    }

    @Test
    fun `gradle_docs offset and limit return exactly those page lines`() = runTest {
        val content = numberedLines(2000)
        val text = readPage("javadoc/index-all.md", content, offset = 1200, limit = 60)

        assertEquals(content.lines().subList(1200, 1260), text.substringBefore("\n---\nPagination:").lines())
        assertTrue(text.contains("Showing lines 1201 to 1260 of 2000."), text.takeLast(300))
        assertTrue(text.contains("`offset=1260`, `limit=60`"), text.takeLast(300))
    }

    @Test
    fun `gradle_docs supports pagination for search results`() = runTest {
        val results = (1..5).map { i ->
            DocsSearchResult("title$i", "path$i", "snippet$i", "tag$i")
        }

        coEvery {
            with(any<dev.rnett.gradle.mcp.ProgressReporter>()) {
                mockDocsService.searchDocs("test", any())
            }
        } returns DocsSearchResponse(results)

        val response = server.client.callTool(
            ToolNames.GRADLE_DOCS, buildJsonObject {
                put("query", "test")
                put("pagination", buildJsonObject {
                    put("offset", 1)
                    put("limit", 2)
                })
            }
        ) as CallToolResult

        val text = (response.content.first() as TextContent).text
        assertTrue(text!!.contains("### title2"))
        assertTrue(text.contains("### title3"))
        assertTrue(!text.contains("### title1"))
        assertTrue(text.contains("Showing matches 2 to 3 of 5"))
    }

    @Test
    fun `gradle_docs stops a search with long results under 10 KB and offers the next offset`() = runTest {
        val results = (1..20).map { i ->
            DocsSearchResult("title$i", "path$i", "snippet $i ".padEnd(1_500, 'x'), "tag$i")
        }

        coEvery {
            with(any<dev.rnett.gradle.mcp.ProgressReporter>()) {
                mockDocsService.searchDocs("long", any())
            }
        } returns DocsSearchResponse(results)

        val response = server.client.callTool(
            ToolNames.GRADLE_DOCS, buildJsonObject {
                put("query", "long")
            }
        ) as CallToolResult

        val text = (response.content.first() as TextContent).text!!
        assertTrue(text.utf8Size() < 10_000, "The result should stay under 10,000 bytes, was ${text.utf8Size()}")
        val shown = Regex("""Showing matches 1 to (\d+) of 20\.""").find(text)?.groupValues?.get(1)?.toInt()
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

        val response = server.client.callTool(
            ToolNames.GRADLE_DOCS, buildJsonObject {
                put("pagination", buildJsonObject {
                    put("offset", 2)
                    put("limit", 2)
                })
            }
        ) as CallToolResult

        val text = (response.content.first() as TextContent).text
        assertTrue(text!!.contains("Display 3"))
        assertTrue(text.contains("Display 4"))
        assertTrue(!text.contains("Display 1"))
        assertTrue(text.contains("Showing sections 3 to 4 of 5"))
    }

    @Test
    fun `gradle_docs returns error and sets isError`() = runTest {
        coEvery {
            with(any<dev.rnett.gradle.mcp.ProgressReporter>()) {
                mockDocsService.searchDocs("invalid query", any())
            }
        } returns DocsSearchResponse(emptyList(), error = "Lucene Syntax Error")

        val response = server.client.callTool(
            ToolNames.GRADLE_DOCS, buildJsonObject {
                put("query", "invalid query")
            }
        ) as CallToolResult

        assertEquals(true, response.isError, "isError should be true for search results with errors")
        val text = (response.content.first() as TextContent).text
        assertTrue(text!!.contains("Lucene Syntax Error"))
    }
}
