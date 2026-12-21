package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.gradle.ProblemAggregation
import dev.rnett.gradle.mcp.gradle.ProblemId
import dev.rnett.gradle.mcp.gradle.ProblemSeverity
import dev.rnett.gradle.mcp.gradle.build.Build
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import dev.rnett.gradle.mcp.gradle.build.FinishedBuild
import dev.rnett.gradle.mcp.gradle.build.GradleFeature
import dev.rnett.gradle.mcp.gradle.build.notReportedNote
import kotlinx.serialization.Serializable

/** Where an agent looks for what a build's problems report would have said, on a Gradle too old to report one. */
internal const val PROBLEMS_ELSEWHERE = "Read the failures and console instead."

object OutputFormatter {
    fun <T> listResults(results: Collection<T>, limit: Int, indent: String = "", item: (T) -> String): String {
        if (results.isEmpty()) return ""
        return buildString {
            results.take(limit).forEach {
                append("$indent - ")
                appendLine(item(it))
            }
            if (results.size > limit) {
                appendLine("$indent ... ${results.size - limit} more not shown.")
            }
        }
    }

    fun listGroupedTests(tests: Collection<dev.rnett.gradle.mcp.gradle.build.TestResult>, limit: Int, indent: String = ""): String {
        if (tests.isEmpty()) return ""
        val grouped = tests.groupBy { it.suiteName }
        return buildString {
            var count = 0
            val sortedSuites = grouped.keys.sortedWith(nullsFirst(naturalOrder()))
            for (suite in sortedSuites) {
                if (count >= limit) break
                val suiteTests = grouped[suite]!!
                append(indent)
                append("- ")
                appendLine(suite ?: "Unknown Suite")
                for (test in suiteTests) {
                    if (count >= limit) break
                    append(indent)
                    append("  - ")
                    appendLine(test.testName)
                    count++
                }
            }
            if (tests.size > limit) {
                append(indent)
                appendLine("... ${tests.size - limit} more not shown.")
            }
        }
    }
}

/**
 * The build's summary. It stays within [MAX_TEXT_PAGE_BYTES], leaving room for a caller's frame, by showing fewer of the console's
 * last lines; only parts above the console that alone pass it make it longer.
 */
fun Build.toOutputString(includeArgs: Boolean = true): String {
    if (args.isHelp || args.isVersion) {
        return consoleOutput.toString()
    }
    return buildString {
        appendLine("Gradle MCP Build ID: $id")
        if (includeArgs) {
            appendLine("Command line: ${args.renderCommandLine()}")
        }
        appendLine(
            "Status: ${
                if (this@toOutputString is FinishedBuild) {
                    if (this@toOutputString.outcome is BuildOutcome.Success) "Success" else "Failure"
                } else {
                    val failures = testResults.failed.size + (problems.count { it.definition.severity == ProblemSeverity.ERROR })
                    if (failures > 0) {
                        "Running (with $failures errors/test failures reported so far)"
                    } else {
                        "Running (still running, some information may be incomplete)"
                    }
                }
            }"
        )

        if (activeOperations.isNotEmpty()) {
            appendLine("Active Tasks: ${activeOperations.joinToString(", ")}")
        }

        appendLine()
        val buildFailures = if (this@toOutputString is FinishedBuild) {
            allBuildFailures.values
        } else {
            testResults.failed.flatMap { it.lastFailures }
        }

        if (buildFailures.isNotEmpty()) {
            appendLine("Recent Error Context:")
            buildFailures.take(3).forEach { failure ->
                appendLine("  Failure ${failure.id.id}: ${failure.message?.lines()?.firstOrNull() ?: "No message"}")
                failure.description?.lines()?.take(5)?.forEach { appendLine("    $it") }
                if ((failure.description?.lines()?.size ?: 0) > 5) appendLine("    ...")
            }
            appendLine()

            appendLine("Failures Summary: ${buildFailures.size}")
            appendLine("  To see all build-level failures, call `${ToolNames.QUERY_BUILD}(buildId=\"$id\", kind=\"FAILURES\")`.")
            appendLine("  To see details for a specific failure, call `${ToolNames.QUERY_BUILD}(buildId=\"$id\", kind=\"FAILURES\", query=\"ID\")`.")
            appendLine(OutputFormatter.listResults(buildFailures, 10) {
                buildString {
                    append(it.id.id)
                    if (it.message != null)
                        append(": ${it.message}")
                }
            })
        }

        fun formatProblem(e: Pair<ProblemId, ProblemsSummary.ProblemSummary>) = buildString {
            append(e.second.displayName ?: "N/A")
            append(" ")
            append("(id: ${e.first.id})")
            append(" ")
            append(" - occurred ${e.second.occurences} times")
        }

        val problemsNote = notReportedNote(GradleFeature.PROBLEMS)
        val problemsSummary = problems.toSummary()
        if (problemsNote != null) {
            appendLine("Problems:     $problemsNote $PROBLEMS_ELSEWHERE")
        } else {
            appendLine("Problems:     ${problemsSummary.totalCount}")
        }
        if (problemsSummary.totalCount > 0) {
            appendLine("  To see all problems, call `${ToolNames.QUERY_BUILD}(buildId=\"$id\", kind=\"PROBLEMS\")`.")
            appendLine("  To see details for a specific problem, call `${ToolNames.QUERY_BUILD}(buildId=\"$id\", kind=\"PROBLEMS\", query=\"ID\")`.")
            if (problemsSummary.errorCounts.isNotEmpty()) {
                appendLine("  Errors:     ${problemsSummary.errorCounts.size}")
                appendLine(OutputFormatter.listResults(problemsSummary.errorCounts.toList(), 5, item = ::formatProblem))
            }
            if (problemsSummary.warningCounts.isNotEmpty()) {
                appendLine("  Warnings:   ${problemsSummary.warningCounts.size}")
                appendLine(OutputFormatter.listResults(problemsSummary.warningCounts.toList(), 3, item = ::formatProblem))
            }
            if (problemsSummary.adviceCounts.isNotEmpty()) {
                appendLine("  Advice:     ${problemsSummary.adviceCounts.size}")
                appendLine(OutputFormatter.listResults(problemsSummary.adviceCounts.toList(), 3, item = ::formatProblem))
            }
            if (problemsSummary.otherCounts.isNotEmpty()) {
                appendLine("  Other:      ${problemsSummary.otherCounts.size}")
                appendLine(OutputFormatter.listResults(problemsSummary.otherCounts.toList(), 3, item = ::formatProblem))
            }
        }
        appendLine()

        appendLine("Tests:      ${testResults.totalCount}")
        if (testResults.totalCount > 0) {
            appendLine("  To see all test results, call `${ToolNames.QUERY_BUILD}(buildId=\"$id\", kind=\"TESTS\")`.")
            appendLine("  To see details and console output for a specific individual test, call `${ToolNames.QUERY_BUILD}(buildId=\"$id\", kind=\"TESTS\", query=\"FULL_TEST_NAME\")`.")
            appendLine("  Passed:   ${testResults.passed.size}")
            appendLine("  Skipped:  ${testResults.skipped.size}")
            appendLine("  Failed:   ${testResults.failed.size}")
            if (testResults.flaky.isNotEmpty()) {
                appendLine("  Flaky:    ${testResults.flaky.size}")
            }
            if (testResults.cancelled.isNotEmpty()) {
                if (this@toOutputString is FinishedBuild) {
                    appendLine("  Cancelled: ${testResults.cancelled.size}")
                } else {
                    appendLine("  In Progress: ${testResults.cancelled.size}")
                }
            }
            append(OutputFormatter.listGroupedTests(testResults.failed, 20, "  "))
            if (testResults.flaky.isNotEmpty()) {
                appendLine("  Flaky tests, which failed and also passed when retried:")
                append(OutputFormatter.listGroupedTests(testResults.flaky, 20, "  "))
            }
            if (this@toOutputString is FinishedBuild) {
                append(OutputFormatter.listGroupedTests(testResults.cancelled, 20, "  "))
            }
        }

        appendLine("Work:")
        val phasesNote = notReportedNote(GradleFeature.BUILD_PHASES)
        if (phasesNote != null) {
            appendLine("  $phasesNote")
        } else {
            phaseCounts.forEach { (bucket, count) ->
                if (count.totalItems == 0L) {
                    // The total is unknown for absent/unbucketed phases; a `3/0` ratio would be misleading,
                    // so render a bare count instead. A known total keeps the completed/total ratio.
                    appendLine("  $bucket: ${count.completedItems} completed")
                } else {
                    appendLine("  $bucket: ${count.completedItems}/${count.totalItems} completed")
                }
            }
        }
        configCacheReportPointer?.let { appendLine("Configuration Cache Report: $it") }

        val lineLimit = if (this@toOutputString.status == BuildOutcome.Success) 10 else 50
        val output = consoleOutput.toString()
        // Count total lines by counting newlines — O(n) chars but no String allocations
        val totalLines = output.count { it == '\n' } + if (output.isEmpty() || output.last() == '\n') 0 else 1
        val consoleCall = "`${ToolNames.QUERY_BUILD}(buildId=\"$id\", kind=\"CONSOLE\")`"
        fun consoleHeader(shown: Int, cutBySize: Boolean) =
            "Console output: $totalLines lines, last $shown shown" + if (cutBySize) " to stay under 10 KB; call $consoleCall for more" else ""

        // The console's end gets the room the parts above leave, reserving the longest form of its header line.
        val room = MAX_TEXT_PAGE_BYTES - utf8Size() - consoleHeader(lineLimit, true).utf8Size() - 1
        val tail = takeLinesWithin(output.linesFromEnd().take(lineLimit).map { "  $it" }, room - 1).asReversed()
        appendLine(consoleHeader(tail.size, cutBySize = tail.size < minOf(lineLimit, totalLines)))
        tail.forEach { appendLine(it) }
    }
}

/**
 * The lines of this text from its last back to its first, without the newline that ends it.
 * Scans from the end so a long console (a build run with `--info` can have millions of lines) is never split whole.
 */
private fun String.linesFromEnd(): Sequence<String> = sequence {
    if (isEmpty()) return@sequence
    var end = if (last() == '\n') length - 1 else length
    while (end >= 0) {
        val start = lastIndexOf('\n', end - 1) + 1
        yield(substring(start, end))
        end = start - 1
    }
}

fun List<ProblemAggregation>.toSummary(): ProblemsSummary {
    val grouped = this.groupBy { it.definition.severity }
    fun counts(severity: ProblemSeverity) = grouped[severity].orEmpty().associate { it.definition.id to ProblemsSummary.ProblemSummary(it.definition.displayName, it.numberOfOccurrences) }
    return ProblemsSummary(
        errorCounts = counts(ProblemSeverity.ERROR),
        warningCounts = counts(ProblemSeverity.WARNING),
        adviceCounts = counts(ProblemSeverity.ADVICE),
        otherCounts = counts(ProblemSeverity.OTHER)
    )
}


@Serializable
data class ProblemsSummary(
    val errorCounts: Map<ProblemId, ProblemSummary>,
    val warningCounts: Map<ProblemId, ProblemSummary>,
    val adviceCounts: Map<ProblemId, ProblemSummary>,
    val otherCounts: Map<ProblemId, ProblemSummary>
) {
    val totalCount = errorCounts.values.sumOf { it.occurences } + warningCounts.values.sumOf { it.occurences } + adviceCounts.values.sumOf { it.occurences } + otherCounts.values.sumOf { it.occurences }

    @Serializable
    data class ProblemSummary(
        val displayName: String?,
        val occurences: Int
    )
}