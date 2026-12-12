package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import dev.rnett.gradle.mcp.gradle.BuildId
import dev.rnett.gradle.mcp.gradle.GradleInvocationArguments
import dev.rnett.gradle.mcp.gradle.ProblemAggregation
import dev.rnett.gradle.mcp.gradle.ProblemId
import dev.rnett.gradle.mcp.gradle.ProblemSeverity
import dev.rnett.gradle.mcp.gradle.build.BuildComponentOutcome
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import dev.rnett.gradle.mcp.gradle.build.Failure
import dev.rnett.gradle.mcp.gradle.build.FailureId
import dev.rnett.gradle.mcp.gradle.build.FinishedBuild
import dev.rnett.gradle.mcp.gradle.build.TaskResult
import dev.rnett.gradle.mcp.gradle.build.TestResult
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
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** One expanded test, task, failure or problem is paged by lines, and every page of `query_build` stays under 10 KB. */
@OptIn(ExperimentalUuidApi::class)
class GradleBuildLookupItemPagingTest : BaseMcpServerTest() {

    /** About 31 KB over 300 lines. */
    private val bigOutput = (1..300).joinToString("\n") { "output line $it ${"x".repeat(90)}" }

    private fun storeBuild(
        testResults: TestResults = TestResults(emptySet(), emptySet(), emptySet()),
        taskResults: Map<String, TaskResult> = emptyMap(),
        problems: List<ProblemAggregation> = emptyList(),
        outcome: BuildOutcome = BuildOutcome.Success,
        consoleOutput: String = "Synthetic build console",
        taskOutputCapturingFailed: Boolean = false
    ): BuildId {
        val build = FinishedBuild(
            id = BuildId(Uuid.random().toString()),
            startTime = Clock.System.now(),
            args = GradleInvocationArguments.DEFAULT,
            consoleOutput = consoleOutput,
            publishedScans = emptyList(),
            testResults = testResults,
            problemAggregations = if (problems.isEmpty()) emptyMap() else mapOf(ProblemSeverity.ERROR to problems),
            taskResults = taskResults,
            taskOutputCapturingFailed = taskOutputCapturingFailed,
            outcome = outcome,
            finishTime = Clock.System.now()
        )
        buildManager.storeResult(build)
        return build.id
    }

    private fun test(name: String, output: String) =
        TestResult(name, "com.example.Big", output, 1.seconds, null, BuildComponentOutcome.SUCCESS, emptyMap(), emptyList(), taskPath = ":test")

    private suspend fun query(buildId: BuildId, kind: String, query: String?, offset: Int? = null, limit: Int? = null, outputFile: String? = null): String {
        val response = server.client.callTool("query_build", buildJsonObject {
            put("buildId", buildId.id)
            put("kind", kind)
            query?.let { put("query", it) }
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

    private val nextPage = Regex("`offset=(\\d+)`, `limit=(\\d+)`")

    /** Reads every page of an expansion by following each page's next offset, checking each stays under 10 KB. */
    private suspend fun readAllPages(buildId: BuildId, kind: String, query: String): List<String> {
        val pages = mutableListOf(query(buildId, kind, query))
        while (true) {
            val page = pages.last()
            assertTrue(page.utf8Size() < 10_000, "a page was ${page.utf8Size()} bytes")
            val (offset, limit) = nextPage.find(page)?.destructured ?: break
            pages += query(buildId, kind, query, offset.toInt(), limit.toInt())
            assertTrue(pages.size < 100, "the pages never ended")
        }
        return pages
    }

    private fun assertPagedWhole(pages: List<String>, header: String, first: String, last: String) {
        val firstPage = pages.first()
        assertTrue(pages.size > 1, "a large item should take several pages")
        assertTrue(firstPage.startsWith("--- BUILD FINISHED ---\n$header\n$first"), "the first page started: ${firstPage.take(200)}")
        assertTrue(Regex("Showing lines 1 to \\d+ of \\d+\\.").containsMatchIn(firstPage), firstPage.takeLast(300))
        assertContains(firstPage, PAGE_SIZE_NOTE)
        assertContains(pages.last(), last)
    }

    @Test
    fun `an expanded test with long output is paged within 10 KB to its last line`() = runTest {
        val id = storeBuild(testResults = TestResults(setOf(test("testBig", bigOutput)), emptySet(), emptySet()))

        assertPagedWhole(readAllPages(id, "TESTS", "com.example.Big.testBig"), "--- Tests ---", "com.example.Big.testBig - SUCCESS", "output line 300 ")
    }

    @Test
    fun `an expanded task with long output is paged within 10 KB to its last line`() = runTest {
        val id = storeBuild(taskResults = mapOf(":app:big" to TaskResult(":app:big", BuildComponentOutcome.SUCCESS, 1.seconds, bigOutput)))

        assertPagedWhole(readAllPages(id, "TASKS", ":app:big"), "--- Tasks ---", "Task: :app:big", "output line 300 ")
    }

    @Test
    fun `guessed task output is paged within 10 KB to its last line`() = runTest {
        val id = storeBuild(
            taskResults = mapOf(":app:guess" to TaskResult(":app:guess", BuildComponentOutcome.SUCCESS, 1.seconds, null)),
            consoleOutput = "> Task :app:guess\n$bigOutput\nBUILD SUCCESSFUL\n",
            taskOutputCapturingFailed = true
        )

        val pages = readAllPages(id, "TASKS", ":app:guess")

        assertPagedWhole(pages, "--- Tasks ---", "Task: :app:guess", "output line 300 ")
        assertContains(pages.first(), "WARNING: Task output capturing failed")
    }

    @Test
    fun `an expanded failure with a long cause chain is paged within 10 KB to its last cause`() = runTest {
        val root = (59 downTo 0).fold(null as Failure?) { cause, depth ->
            Failure(FailureId("f$depth"), "message $depth", "description $depth ${"d".repeat(300)}", listOfNotNull(cause), emptyMap())
        }!!
        val id = storeBuild(outcome = BuildOutcome.Failed(listOf(root)))

        assertPagedWhole(readAllPages(id, "FAILURES", "f0"), "--- Failures ---", "f0 - message 0", "f59 - message 59")
    }

    @Test
    fun `an expanded problem with long details is paged within 10 KB to its last line`() = runTest {
        val problem = ProblemAggregation(
            ProblemAggregation.ProblemDefinition(ProblemId("prob:example.big"), "Big problem", ProblemSeverity.ERROR, null),
            listOf(ProblemAggregation.ProblemOccurence(bigOutput, listOf("build.gradle.kts:1"), emptyList(), emptyList()))
        )
        val id = storeBuild(problems = listOf(problem))

        assertPagedWhole(readAllPages(id, "PROBLEMS", "prob:example.big"), "--- Problems ---", "prob:example.big: Big problem", "output line 300 ")
    }

    @Test
    fun `an expanded item that fits comes back as before, with no footer`() = runTest {
        val id = storeBuild(taskResults = mapOf(":app:small" to TaskResult(":app:small", BuildComponentOutcome.SUCCESS, 1.seconds, "hello")))

        val output = query(id, "TASKS", ":app:small")

        assertEquals(
            "--- BUILD FINISHED ---\n--- Tasks ---\nTask: :app:small\nOutcome: SUCCESS\nDuration: 1s\n\nOutput:\nhello\n\nSee query_build(kind='CONSOLE', buildId='$id') for full logs.\n\n",
            output
        )
    }

    @Test
    fun `an expansion with a limit shows that many lines and no size note`() = runTest {
        val id = storeBuild(testResults = TestResults(setOf(test("testBig", bigOutput)), emptySet(), emptySet()))

        val output = query(id, "TESTS", "com.example.Big.testBig", offset = 0, limit = 5)
        val window = output.substringAfter("--- Tests ---\n").substringBefore("\n---\nPagination:")

        assertEquals(5, window.lines().size, window)
        assertContains(output, "Showing lines 1 to 5 of ")
        assertContains(output, "`offset=5`, `limit=5`")
        assertFalse(output.contains(PAGE_SIZE_NOTE), output)
    }

    @Test
    fun `an expansion read past its end says so with the total`() = runTest {
        val id = storeBuild(testResults = TestResults(setOf(test("testBig", bigOutput)), emptySet(), emptySet()))

        val output = query(id, "TESTS", "com.example.Big.testBig", offset = 10_000)

        assertTrue(Regex("No lines found at the requested offset\\. Total lines: \\d+\\.").containsMatchIn(output), output)
    }

    @Test
    fun `a line in an expanded item longer than a page keeps its start and says to use outputFile`() = runTest {
        val long = "x".repeat(30_000)
        val id = storeBuild(taskResults = mapOf(":app:long" to TaskResult(":app:long", BuildComponentOutcome.SUCCESS, 1.seconds, long)))

        val pages = readAllPages(id, "TASKS", ":app:long")
        val cut = pages.single { "[Cut here:" in it }

        assertContains(cut, "xxxx\n[Cut here: this line is 30000 characters, longer than a page, and the rest of it can't be paged to. Use `outputFile` to get it whole.]")
        assertContains(pages.last(), "for full logs.")
    }

    @Test
    fun `outputFile on a large expansion writes all of it`() = runTest {
        val id = storeBuild(testResults = TestResults(setOf(test("testBig", bigOutput)), emptySet(), emptySet()))
        val file = Path(tempDir.toString(), "test.txt")

        query(id, "TESTS", "com.example.Big.testBig", outputFile = file.toString())
        val content = file.readText()

        assertContains(content, bigOutput)
        assertFalse(content.contains("Pagination:"), content.takeLast(300))
    }

    @Test
    fun `a list the size ends says so, and one the limit ends does not`() = runTest {
        val tasks = (1..50).associate { ":t$it" to TaskResult(":t$it", BuildComponentOutcome.SUCCESS, 1.seconds, null, provenance = "p".repeat(500)) }
        val id = storeBuild(taskResults = tasks)

        val bySize = query(id, "TASKS", null, offset = 0, limit = 50)
        val byLimit = query(id, "TASKS", null, offset = 0, limit = 5)

        assertTrue(bySize.utf8Size() < 10_000, "the result was ${bySize.utf8Size()} bytes")
        assertContains(bySize, PAGE_SIZE_NOTE)
        assertContains(byLimit, "tasks 1 to 5 of 50")
        assertFalse(byLimit.contains(PAGE_SIZE_NOTE), byLimit)
    }

    @Test
    fun `a list without a limit shows 20`() = runTest {
        val id = storeBuild(taskResults = (1..50).associate { ":t$it" to TaskResult(":t$it", BuildComponentOutcome.SUCCESS, 1.seconds, null) })

        val output = query(id, "TASKS", null)

        assertContains(output, "tasks 1 to 20 of 50")
        assertContains(output, "`offset=20`, `limit=20`")
    }
}
