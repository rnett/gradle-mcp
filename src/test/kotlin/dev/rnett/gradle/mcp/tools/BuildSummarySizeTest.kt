package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.gradle.BuildId
import dev.rnett.gradle.mcp.gradle.GradleInvocationArguments
import dev.rnett.gradle.mcp.gradle.build.BuildComponentOutcome
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import dev.rnett.gradle.mcp.gradle.build.FinishedBuild
import dev.rnett.gradle.mcp.gradle.build.RunningBuild
import dev.rnett.gradle.mcp.gradle.build.TestAttempt
import dev.rnett.gradle.mcp.gradle.build.TestResults
import kotlinx.coroutines.test.runTest
import org.gradle.tooling.GradleConnector
import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

class BuildSummarySizeTest {

    private fun finishedBuild(console: String, outcome: BuildOutcome, testResults: TestResults = TestResults.EMPTY) = FinishedBuild(
        id = BuildId("summary-build"),
        args = GradleInvocationArguments.DEFAULT,
        startTime = Clock.System.now(),
        consoleOutput = console,
        publishedScans = emptyList(),
        testResults = testResults,
        problemAggregations = emptyMap(),
        taskResults = emptyMap(),
        outcome = outcome,
        finishTime = Clock.System.now()
    )

    @Test
    fun `a failed build's summary gives the console's end the room its failed tests leave`() {
        val consoleLines = (1..50).map { "console line $it ".padEnd(300, 'c') }
        val testNames = (1..20).map { "test$it ".padEnd(200, 't') }
        val tests = TestResults(testNames.map {
            TestAttempt(it, "com.example.LongParameterizedTest", null, 1.seconds, emptyList(), BuildComponentOutcome.FAILED, emptyMap(), emptyList(), taskPath = ":app:test")
        })
        val build = finishedBuild(consoleLines.joinToString("\n") + "\n", BuildOutcome.Failed(emptyList()), tests)

        val output = build.toOutputString()

        assertTrue(output.utf8Size() <= MAX_TEXT_PAGE_BYTES, "Summary was ${output.utf8Size()} bytes")
        testNames.forEach { assertContains(output, it) }
        val header = assertNotNull(
            Regex("""Console output: 50 lines, last (\d+) shown to stay under 10 KB; call `query_build\(buildId="summary-build", kind="CONSOLE"\)` for more""").find(output),
            output
        )
        val shown = header.groupValues[1].toInt()
        assertTrue(shown in 1..<50, "Shown $shown")
        assertTrue(output.endsWith(consoleLines.takeLast(shown).joinToString("") { "  $it\n" }), output)
        assertFalse(output.contains(consoleLines[49 - shown]))
    }

    @Test
    fun `a running build's summary shows no console line when its last line is longer than the room left`() = runTest {
        val build = RunningBuild(
            id = BuildId("running-build"),
            args = GradleInvocationArguments.DEFAULT,
            startTime = Clock.System.now(),
            projectRoot = Path("."),
            logBuffer = StringBuffer("> Task :app:compileKotlin\n> Task :app:run\n" + "x".repeat(30_000)),
            cancellationTokenSource = GradleConnector.newCancellationTokenSource(),
            scope = backgroundScope
        )

        val output = build.toOutputString()

        assertTrue(output.utf8Size() <= MAX_TEXT_PAGE_BYTES, "Summary was ${output.utf8Size()} bytes")
        assertTrue(
            output.endsWith("Console output: 3 lines, last 0 shown to stay under 10 KB; call `query_build(buildId=\"running-build\", kind=\"CONSOLE\")` for more\n"),
            output
        )
    }

    @Test
    fun `a successful build's summary with short lines shows its last 10 lines`() {
        val consoleLines = (1..30).map { "line $it" }
        val build = finishedBuild(consoleLines.joinToString("\n") + "\n", BuildOutcome.Success)

        val output = build.toOutputString()

        assertTrue(
            output.endsWith("Console output: 30 lines, last 10 shown\n" + consoleLines.takeLast(10).joinToString("") { "  $it\n" }),
            output
        )
    }
}
