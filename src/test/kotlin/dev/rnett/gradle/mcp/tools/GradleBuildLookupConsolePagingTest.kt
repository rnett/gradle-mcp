package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import dev.rnett.gradle.mcp.gradle.BuildId
import dev.rnett.gradle.mcp.gradle.GradleInvocationArguments
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import dev.rnett.gradle.mcp.gradle.build.FinishedBuild
import dev.rnett.gradle.mcp.gradle.build.TestResults
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import kotlin.io.path.Path
import kotlin.io.path.readText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
class GradleBuildLookupConsolePagingTest : BaseMcpServerTest() {

    private val fiftyLines = (1..50).joinToString("") { "Line $it\n" }

    private fun storeBuild(console: String): BuildId {
        val build = FinishedBuild(
            id = BuildId(Uuid.random().toString()),
            startTime = Clock.System.now(),
            args = GradleInvocationArguments.DEFAULT,
            consoleOutput = console,
            publishedScans = emptyList(),
            testResults = TestResults(emptySet(), emptySet(), emptySet()),
            problemAggregations = emptyMap(),
            taskResults = emptyMap(),
            outcome = BuildOutcome.Success,
            finishTime = Clock.System.now()
        )
        buildManager.storeResult(build)
        return build.id
    }

    /** Calls `query_build` for the console, with `pagination` holding only the given fields, as an agent would send it. */
    private suspend fun readConsole(buildId: BuildId, offset: Int? = null, limit: Int? = null, outputFile: String? = null): String {
        val response = server.client.callTool("query_build", buildJsonObject {
            put("buildId", buildId.id)
            put("kind", "CONSOLE")
            if (offset != null || limit != null) {
                put("pagination", buildJsonObject {
                    offset?.let { put("offset", it) }
                    limit?.let { put("limit", it) }
                })
            }
            outputFile?.let { put("outputFile", it) }
        }) as CallToolResult
        return requireNotNull((response.content.first() as TextContent).text)
    }

    private fun shownLineNumbers(output: String): List<Int> =
        Regex("^Line (\\d+)$", RegexOption.MULTILINE).findAll(output).map { it.groupValues[1].toInt() }.toList()

    private fun window(output: String): String =
        output.substringAfter("--- Console Output ---\n").substringBefore("\n---\nPagination:")

    @Test
    fun `no pagination shows the last lines and points at the lines before`() = runTest {
        val id = storeBuild(fiftyLines)

        val output = readConsole(id)

        assertEquals((31..50).toList(), shownLineNumbers(output))
        assertContains(output, "lines 31 to 50 of 50")
        assertContains(output, "To see earlier lines, use: `offset=10`, `limit=20`")
        assertFalse(output.contains("To see later lines"), output)
    }

    @Test
    fun `following the earlier-lines hint reads the lines just before the tail`() = runTest {
        val id = storeBuild(fiftyLines)

        val output = readConsole(id, offset = 10, limit = 20)

        assertEquals((11..30).toList(), shownLineNumbers(output))
        assertContains(output, "To see earlier lines, use: `offset=0`, `limit=10`")
        assertContains(output, "To see later lines, use: `offset=30`, `limit=20`")
    }

    @Test
    fun `an explicit offset of 0 reads from the first line`() = runTest {
        val id = storeBuild(fiftyLines)

        val output = readConsole(id, offset = 0, limit = 10)

        assertEquals((1..10).toList(), shownLineNumbers(output))
        assertContains(output, "lines 1 to 10 of 50")
        assertContains(output, "`offset=10`, `limit=10`")
        assertFalse(output.contains("To see earlier lines"), output)
    }

    @Test
    fun `a limit without an offset shows that many lines from the end`() = runTest {
        val id = storeBuild(fiftyLines)

        val output = readConsole(id, limit = 5)

        assertEquals((46..50).toList(), shownLineNumbers(output))
        assertContains(output, "To see earlier lines, use: `offset=40`, `limit=5`")
    }

    @Test
    fun `an offset past the end says so`() = runTest {
        val id = storeBuild(fiftyLines)

        val output = readConsole(id, offset = 50)

        assertContains(output, "No lines found at the requested offset. Total lines: 50.")
    }

    @Test
    fun `no page ends with an empty line`() = runTest {
        val id = storeBuild(fiftyLines)

        for (output in listOf(readConsole(id), readConsole(id, offset = 40, limit = 20), readConsole(id, offset = 0, limit = 100))) {
            assertTrue(window(output).endsWith("Line 50"), output)
        }
    }

    @Test
    fun `a tail the budget cuts still ends with the last line`() = runTest {
        val longLines = (1..20).joinToString("") { "Line $it ${"x".repeat(2_000)}\n" }
        val id = storeBuild(longLines)

        val output = readConsole(id)
        val window = window(output)

        assertTrue(output.utf8Size() < 10_000, "the result was ${output.utf8Size()} bytes")
        assertTrue(window.endsWith("Line 20 ${"x".repeat(2_000)}"), "the tail should end with the last line")
        assertContains(output, "of 20")
    }

    @Test
    fun `an unlimited read from an offset stops at the budget and names a concrete limit`() = runTest {
        // Long enough that the budget cuts the page, short enough that it holds more lines than the offset.
        val longLines = (1..50).joinToString("") { "Line $it ${"x".repeat(500)}\n" }
        val id = storeBuild(longLines)

        val output = readConsole(id, offset = 5, limit = Int.MAX_VALUE)
        val window = window(output)
        val shown = window.lines().size

        assertTrue(output.utf8Size() < 10_000, "the result was ${output.utf8Size()} bytes")
        assertTrue(window.startsWith("Line 6 "), "the window should start at offset 5")
        assertContains(output, "To see later lines, use: `offset=${5 + shown}`, `limit=$shown`")
        assertContains(output, "To see earlier lines, use: `offset=0`, `limit=5`")
        assertContains(output, PAGE_SIZE_NOTE)
    }

    @Test
    fun `a page the size ends says so, and one the limit ends does not`() = runTest {
        val longLines = (1..50).joinToString("") { "Line $it ${"x".repeat(500)}\n" }
        val id = storeBuild(longLines)

        val bySize = readConsole(id, offset = 0, limit = 50)
        val byLimit = readConsole(id, offset = 0, limit = 5)

        assertTrue(bySize.utf8Size() < 10_000, "the result was ${bySize.utf8Size()} bytes")
        assertContains(bySize, PAGE_SIZE_NOTE)
        assertContains(byLimit, "lines 1 to 5 of 50")
        assertFalse(byLimit.contains(PAGE_SIZE_NOTE), byLimit)
    }

    @Test
    fun `a last line longer than a page is cut, says so and points at the lines before`() = runTest {
        val classpath = "-classpath " + "x".repeat(30_000)
        val id = storeBuild("Line 1\nLine 2\n$classpath\n")

        val output = readConsole(id)
        val (kept, note) = window(output).split("\n")

        assertTrue(output.utf8Size() < 10_000, "the result was ${output.utf8Size()} bytes")
        assertTrue(classpath.startsWith(kept) && kept.length > 5_000, "the window should hold the start of the long line, but held ${kept.length} chars")
        assertEquals("[Cut here: this line is ${classpath.length} characters, longer than a page, and the rest of it can't be paged to. Use `outputFile` to get the console whole.]", note)
        assertContains(output, "lines 3 to 3 of 3")
        assertContains(output, "To see earlier lines, use: `offset=0`, `limit=2`")
    }

    @Test
    fun `a line longer than a page read from an offset is cut and the next line is on the next page`() = runTest {
        val id = storeBuild("Line 1\n${"x".repeat(30_000)}\nLine 3\n")

        val output = readConsole(id, offset = 1)

        assertTrue(output.utf8Size() < 10_000, "the result was ${output.utf8Size()} bytes")
        assertContains(output, "longer than a page, and the rest of it can't be paged to.")
        assertEquals(emptyList(), shownLineNumbers(output))
        assertContains(output, "To see later lines, use: `offset=2`")
    }

    /** Calls `query_build` for the console lines matching [query]. */
    private suspend fun searchConsole(buildId: BuildId, query: String, outputFile: String? = null): String {
        val response = server.client.callTool("query_build", buildJsonObject {
            put("buildId", buildId.id)
            put("kind", "CONSOLE")
            put("query", query)
            outputFile?.let { put("outputFile", it) }
        }) as CallToolResult
        return requireNotNull((response.content.first() as TextContent).text)
    }

    @Test
    fun `a search whose matches are long stops under 10 KB and offers the next offset`() = runTest {
        val longLines = (1..20).joinToString("") { "Line $it ${"語".repeat(500)}\n" }
        val id = storeBuild(longLines)

        val output = searchConsole(id, "Line")

        assertTrue(output.utf8Size() < 10_000, "the result was ${output.utf8Size()} bytes")
        val shown = Regex("""Showing matched lines 1 to (\d+) of 20\.""").find(output)?.groupValues?.get(1)?.toInt()
        assertTrue(shown != null && shown < 20, output.takeLast(300))
        assertContains(output, "`offset=$shown`, `limit=20`")
    }

    @Test
    fun `a search whose first match is longer than a page cuts it and says so`() = runTest {
        val id = storeBuild("Line 1 ${"x".repeat(30_000)}\nLine 2\n")

        val output = searchConsole(id, "Line")

        assertTrue(output.utf8Size() < 10_000, "the result was ${output.utf8Size()} bytes")
        assertContains(output, "1: Line 1 xxx")
        assertContains(output, "[Cut here: this one is longer than a page on its own, and the rest of it can't be paged to. Use `outputFile` to get the console whole.]")
        assertContains(output, "matched lines 1 to 1 of 2")
    }

    @Test
    fun `a search written to outputFile holds every match`() = runTest {
        val longLines = (1..20).joinToString("") { "Line $it ${"語".repeat(500)}\n" }
        val id = storeBuild(longLines)
        val file = Path(tempDir.toString(), "matches.txt")

        searchConsole(id, "Line", outputFile = file.toString())
        val content = file.readText()

        assertEquals((1..20).map { "$it: Line $it" }, content.lines().filter { it.contains(": Line ") }.map { it.substringBefore(" 語") })
    }

    @Test
    fun `outputFile holds every line and no footer`() = runTest {
        val id = storeBuild(fiftyLines)
        val file = Path(tempDir.toString(), "console.txt")

        readConsole(id, offset = 20, limit = 10, outputFile = file.toString())
        val content = file.readText()

        assertEquals((1..50).toList(), shownLineNumbers(content))
        assertFalse(content.contains("Pagination:"), content)
    }
}
