package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.gradle.BuildId
import dev.rnett.gradle.mcp.gradle.BuildManager
import dev.rnett.gradle.mcp.gradle.build.Build
import dev.rnett.gradle.mcp.gradle.build.BuildComponentOutcome
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import dev.rnett.gradle.mcp.gradle.build.FinishedBuild
import dev.rnett.gradle.mcp.gradle.build.GradleFeature
import dev.rnett.gradle.mcp.gradle.build.RunningBuild
import dev.rnett.gradle.mcp.gradle.build.TestAttempt
import dev.rnett.gradle.mcp.gradle.build.notReportedNote
import dev.rnett.gradle.mcp.mcp.McpServerComponent
import dev.rnett.gradle.mcp.mcp.ToolCallResult
import dev.rnett.gradle.mcp.mcp.currentCallBound
import io.github.smiley4.schemakenerator.core.annotations.Description
import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlin.io.path.Path
import kotlin.io.path.absolutePathString
import kotlin.io.path.writeText
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.uuid.ExperimentalUuidApi

private const val CONSOLE_CUT_HINT = " Use `outputFile` to get the console whole."
private const val ITEM_CUT_HINT = " Use `outputFile` to get it whole."

class GradleBuildLookupTools(val buildResults: BuildManager) : McpServerComponent("Lookup Tools", "Tools for looking up detailed information about past Gradle builds ran by this MCP server.") {

    override suspend fun close() {
        buildResults.close()
    }

    @Serializable
    enum class QueryKind { DASHBOARD, CONSOLE, TASKS, TESTS, FAILURES, PROBLEMS }

    /**
     * [PaginationInput] whose fields can be left out: an unfiltered CONSOLE without [offset] shows its last [limit] lines,
     * and each view supplies its own default [limit], through [fromStart] for lists and [asRead] for an expanded item.
     */
    @Serializable
    data class QueryPagination(
        val offset: Int? = null,
        val limit: Int? = null
    ) {
        init {
            require(offset == null || offset >= 0) { "Offset must be greater than or equal to 0, but was $offset" }
            require(limit == null || limit >= 1) { "Limit must be greater than or equal to 1, but was $limit" }
        }

        /** For a list, the build list or the console: 20 items when [limit] is left out. */
        fun fromStart(): PaginationInput = PaginationInput(offset ?: 0, limit ?: 20)

        /** For an expanded item, read by lines: every line that fits when [limit] is left out. */
        fun asRead(): PaginationInput = PaginationInput(offset ?: 0, limit ?: Int.MAX_VALUE)
    }

    @Serializable
    data class QueryBuildArgs(
        @Description("The Build ID to read. Left out, recent builds are listed, whatever the `kind`.")
        val buildId: BuildId? = null,

        @Description("What to read. Defaults to DASHBOARD.")
        val kind: QueryKind = QueryKind.DASHBOARD,

        @Description(
            "Depends on `kind`. TASKS: a task path prefix. TESTS: a test name prefix. FAILURES and PROBLEMS: an exact ID from the list. " +
                    "CONSOLE: a regex; matching lines are listed with their line numbers, from the start of the log. " +
                    "When a TASKS, TESTS, FAILURES or PROBLEMS query matches one item, its details are shown; an exact name is shown even when longer names share it as a prefix."
        )
        val query: String? = null,

        @Description("Writes the whole result, unpaged, to this path instead of returning it.")
        val outputFile: String? = null,

        @Description(
            "`offset` is the zero-based first item and `limit` the number of items (default 20). For CONSOLE without a `query`, leaving `offset` out shows the last `limit` lines, and an `offset` counts lines from the first line of the log. " +
                    "One test, task, failure or problem shown in detail is read by lines: `offset` is its first line, and leaving `limit` out shows as many lines as fit."
        )
        val pagination: QueryPagination = QueryPagination(),

        @Description("Only tasks or tests with this outcome, such as FAILED. A test the build retried is FLAKY when it both failed and passed; a FAILED test never passed.")
        val outcome: BuildComponentOutcome? = null,

        @Description("Only tests run by tasks whose path starts with this; an exact path wins over longer ones. TESTS only.")
        val taskPath: String? = null
    )

    @Serializable
    data class WaitBuildArgs(
        @Description("The Build ID of a background build.")
        val buildId: BuildId,

        @Description("Most seconds to wait. Defaults to 600. Some clients wait less per call; call again to keep waiting.")
        val timeout: Double = 600.0,

        @Description("Returns when a console line matches this regex, such as a server's startup line.")
        val waitFor: String? = null,

        @Description("Returns when the task at this path completes.")
        val waitForTask: String? = null,

        @Description("Matches only console lines and tasks after this call, ignoring earlier ones.")
        val afterCall: Boolean = false
    )

    /** A result written to `outputFile` is whole, so its lists aren't held to a page. */
    private val QueryBuildArgs.pageBytes: Int get() = if (outputFile != null) Int.MAX_VALUE else MAX_TEXT_PAGE_BYTES

    /**
     * One expanded test, task, failure or problem, paged by lines like a file read, or whole when written to `outputFile`.
     * [text] ends with a newline, which starts no line of its own.
     */
    private fun QueryBuildArgs.pageItem(text: String): String =
        if (outputFile != null) text else "${pageLines(text.removeSuffix("\n"), pagination.asRead(), ITEM_CUT_HINT)}\n"

    private fun getLatestBuildsOutput(args: QueryBuildArgs, onlyCompleted: Boolean): String {
        val maxBuilds = args.pagination.fromStart().limit
        val completed = buildResults.latestFinished(maxBuilds)
        val active = if (onlyCompleted) emptyList() else buildResults.listRunningBuilds()

        val all = (completed.map { it to false } + active.map { it to true })
            .sortedByDescending { (b, _) -> b.startTime }
            .take(maxBuilds)

        if (all.isEmpty()) {
            return "No builds found"
        }

        return buildString {
            appendLine("BuildId | Command line | Seconds ago | Status")
            all.forEach { (build, isActive) ->
                val id = build.id
                val commandLine = build.args.renderCommandLine()
                val secondsAgo = Clock.System.now().minus(build.startTime).inWholeSeconds

                append(id).append(" | ")
                append(commandLine).append(" | ")
                append(secondsAgo).append("s ago | ")

                if (isActive) {
                    appendLine("BUILD IN PROGRESS")
                } else {
                    val br = build as FinishedBuild
                    appendLine(if (br.outcome is BuildOutcome.Success) "SUCCESS" else "FAILURE")
                }
            }
            appendLine()
            appendLine("To inspect a specific build, call `${ToolNames.QUERY_BUILD}(buildId=\"ID\", kind=\"DASHBOARD\")`.")
            appendLine("To see detailed failures, tests, or tasks, use `${ToolNames.QUERY_BUILD}(buildId=\"ID\", kind=\"...\", query=\"...\")`.")
        }
    }

    private fun getDashboardOutput(build: Build, args: QueryBuildArgs): String {
        return buildString {
            if (build is RunningBuild) {
                appendLine("--- BUILD IN PROGRESS ---")
            } else {
                appendLine("--- BUILD FINISHED ---")
            }
            appendLine("--- Summary ---")
            appendLine(build.toOutputString(true))
            appendLine()
            appendLine("--- How to Inspect Details ---")
            appendLine("- Task Outputs:      `kind=\"TASKS\"`, `query=\":path:to:task\"`")
            appendLine("- Build Failures:    `kind=\"FAILURES\"`, `query=\"ID\"`")
            appendLine("- Problems/Errors:   `kind=\"PROBLEMS\"`, `query=\"ID\"`")
            appendLine("- Full Console:      `kind=\"CONSOLE\"`")
            appendLine()
        }
    }

    internal fun getTestsOutput(build: Build, args: QueryBuildArgs): String {
        val query = args.query ?: ""
        val allTests = build.testResults.tests
        // An exact task path wins over longer paths it is a prefix of, as an exact test name does.
        val taskFilter: (String?) -> Boolean = when {
            args.taskPath == null -> { _ -> true }
            allTests.any { it.taskPath == args.taskPath } -> { path -> path == args.taskPath }
            else -> { path -> path?.startsWith(args.taskPath) == true }
        }
        val matched = allTests
            .filter { tr -> tr.fullName.startsWith(query) }
            .filter { tr -> taskFilter(tr.taskPath) }
            .filter { tr -> args.outcome == null || tr.status == args.outcome }
            .sortedByDescending { it.executionDuration }

        // Auto-expand logic
        if (query.isNotEmpty()) {
            // An exact match within the filtered candidate set takes precedence over longer prefix matches.
            val exactMatches = matched.filter { it.fullName == query }
            val candidates = exactMatches.ifEmpty { matched }
            if (candidates.size == 1) {
                val test = candidates.single()
                return args.pageItem(buildString {
                    if (test.fullName != query) {
                        appendLine("Note: Showing details for unique prefix match: ${test.fullName}")
                        appendLine()
                    }
                    append(test.fullName).append(" - ").appendLine(test.status)
                    if (test.status == BuildComponentOutcome.SKIPPED) {
                        appendLine("Gradle doesn't report why a test was skipped; the test's source shows the cause, such as `@Disabled`, `@Ignore`, a disabling condition or a failed assumption.")
                    }
                    val outputNote = build.notReportedNote(GradleFeature.TEST_OUTPUT)
                    if (test.attempts.size == 1) {
                        appendAttempt(test.last, outputNote)
                    } else {
                        appendLine("Duration: ${test.executionDuration} over ${test.attempts.size} attempts")
                        test.attempts.forEach { attempt ->
                            val firstFailureLine = attempt.failures?.firstOrNull()?.message?.lineSequence()?.firstOrNull()
                            appendLine("  Attempt ${attempt.attempt}: ${attempt.status} | ${attempt.executionDuration}${firstFailureLine?.let { " | $it" } ?: ""}")
                        }
                        test.attempts.forEach { attempt ->
                            appendLine()
                            appendLine("--- Attempt ${attempt.attempt} of ${test.attempts.size}: ${attempt.status} ---")
                            appendAttempt(attempt, outputNote)
                        }
                    }
                    appendLine("\nSee query_build(kind='CONSOLE', buildId='${build.id}') for full logs.")
                })
            } else if (candidates.isNotEmpty()) {
                val oneName = candidates.distinctBy { it.fullName }.size == 1
                val paged = paginate(candidates, args.pagination.fromStart(), "test results", maxBytes = args.pageBytes) { tr ->
                    "${tr.fullName} | ${tr.status} | ${tr.executionDuration} | ${tr.taskPath ?: "N/A"}"
                }
                return if (oneName) {
                    "Test '${candidates.first().fullName}' ran in more than one task:\n$paged\nPass `taskPath` to view one.\nSee query_build(kind='CONSOLE', buildId='${build.id}') for full logs."
                } else {
                    "Multiple tests match prefix '$query':\n$paged\nPlease provide a full test name to view details.\nSee query_build(kind='CONSOLE', buildId='${build.id}') for full logs."
                }
            }
        }

        return buildString {
            if (query.isNotEmpty() && matched.isEmpty()) {
                appendLine("Test not found: $query")
                val suiteName = query.substringBeforeLast('.', "")
                if (suiteName.isNotEmpty()) {
                    val suiteTests = allTests.filter { it.suiteName == suiteName }
                    if (suiteTests.isNotEmpty()) {
                        appendLine("Other tests in suite '$suiteName':")
                        suiteTests.take(10).forEach { appendLine("  - ${it.fullName}") }
                        if (suiteTests.size > 10) appendLine("  - ...")
                    }
                }
                val containsMatches = allTests.filter { it.fullName.contains(query, ignoreCase = true) }
                if (containsMatches.isNotEmpty()) {
                    appendLine("Tests containing '$query':")
                    containsMatches.take(10).forEach { appendLine("  - ${it.fullName}") }
                    if (containsMatches.size > 10) appendLine("  - ...")
                }
                if (build.isRunning && suiteName.isEmpty() && containsMatches.isEmpty()) {
                    appendLine("The build is still running, so it may not have been executed yet.")
                }
            } else {
                appendLine("Total matching results: ${matched.size}")
                appendLine("Test | Outcome | Duration | Task | Metadata")
                val paged = paginate(matched, args.pagination.fromStart(), "test results", maxBytes = args.pageBytes) { tr ->
                    "${tr.fullName} | ${tr.status} | ${tr.executionDuration} | ${tr.taskPath ?: "N/A"} | ${tr.last.metadata.mapValues { if (it.value.length > 20) it.value.take(20) + " ... (truncated by gradle-mcp)" else it.value }}"
                }
                append(paged)
            }
            appendLine("\nSee query_build(kind='CONSOLE', buildId='${build.id}') for full logs.")
        }
    }

    /** [outputNote] says the build's Gradle doesn't report a test's own output, in place of the always-empty output. */
    private fun StringBuilder.appendAttempt(attempt: TestAttempt, outputNote: String?) {
        appendLine("Duration: ${attempt.executionDuration}")

        if (!attempt.failures.isNullOrEmpty()) {
            appendLine("Failures:")
            attempt.failures.forEach { f ->
                f.writeFailureTree(this, "  ")
            }
        }

        if (attempt.metadata.isNotEmpty()) {
            appendLine("Metadata:")
            attempt.metadata.forEach { (key, value) ->
                appendLine("  $key: $value")
            }
        }

        if (attempt.attachments.isNotEmpty()) {
            appendLine("Attached files:")
            attempt.attachments.forEach { attachment ->
                appendLine("  ${attachment.path.absolutePathString()}")
            }
        }

        if (outputNote != null) {
            appendLine("Test console output: $outputNote The task's output or the console has it.")
        } else {
            appendLine("Test console output:")
            appendLine(attempt.consoleOutput)
        }
    }

    internal fun getTasksOutput(result: Build, args: QueryBuildArgs): String {
        val query = args.query ?: ""
        val tasks = result.taskResults.values
            .asSequence()
            .filter { it.path.startsWith(query) }
            .filter { args.outcome == null || it.outcome == args.outcome }
            .sortedBy { it.path }
            .toList()

        // Auto-expand logic
        if (query.isNotEmpty()) {
            // An exact path match within the filtered candidate set takes precedence over longer
            // prefix matches, so the exact task expands even when longer-prefix siblings exist.
            val exactMatches = tasks.filter { it.path == query }
            val candidates = if (exactMatches.isNotEmpty()) exactMatches else tasks
            if (candidates.size == 1) {
                val taskResult = candidates.single()
                return args.pageItem(buildString {
                    if (taskResult.path != query) {
                        appendLine("Note: Showing details for unique prefix match: ${taskResult.path}")
                        appendLine()
                    }
                    appendLine("Task: ${taskResult.path}")
                    appendLine("Outcome: ${taskResult.outcome}")
                    appendLine("Duration: ${taskResult.duration}")
                    taskResult.provenance?.let { appendLine("Provenance: $it") }
                    taskResult.reason?.let { appendLine("Reason: $it") }
                    appendLine()

                    val relatedTests = result.testResults.tests.filter { it.taskPath == taskResult.path }
                    if (relatedTests.isNotEmpty()) {
                        val passedCount = relatedTests.count { it.status == BuildComponentOutcome.SUCCESS }
                        val failedCount = relatedTests.count { it.status == BuildComponentOutcome.FAILED }
                        val skippedCount = relatedTests.count { it.status == BuildComponentOutcome.SKIPPED }
                        val flakyCount = relatedTests.count { it.status == BuildComponentOutcome.FLAKY }
                        val cancelledCount = relatedTests.count { it.status == BuildComponentOutcome.CANCELLED }

                        appendLine()
                        appendLine("Tests: ${relatedTests.size} (${passedCount} passed, ${failedCount} failed, ${skippedCount} skipped${if (flakyCount > 0) ", $flakyCount flaky" else ""}${if (cancelledCount > 0) ", $cancelledCount cancelled" else ""})")
                        appendLine("To list all tests for this task, use `query_build(kind='TESTS', query='')` and check filtering.")
                        appendLine()
                    }

                    if (result.taskOutputCapturingFailed) {
                        appendLine("WARNING: Task output capturing failed for this build. Showing guessed output from console if available - may be incomplete or interleaved with other tasks.")
                        val guessed = result.getTaskOutput(taskResult.path, true)
                        if (guessed != null) {
                            appendLine("Guessed Output:")
                            appendLine(guessed)
                        } else {
                            appendLine("No output found for this task.")
                        }
                    } else {
                        if (taskResult.consoleOutput != null) {
                            appendLine("Output:")
                            appendLine(taskResult.consoleOutput)
                        } else {
                            appendLine("No output captured for this task.")
                        }
                    }
                    appendLine("\nSee query_build(kind='CONSOLE', buildId='${result.id}') for full logs.")
                })
            } else if (candidates.size > 1) {
                val paged = paginate(candidates, args.pagination.fromStart(), "tasks", maxBytes = args.pageBytes) { task ->
                    "${task.path}${task.provenance?.let { " ($it)" } ?: ""} | ${task.outcome} | ${task.duration}"
                }
                return "Multiple tasks match prefix '$query':\n$paged\nPlease provide a full task path to view details.\nSee query_build(kind='CONSOLE', buildId='${result.id}') for full logs."
            }
        }

        val tasksWithTests = result.testResults.tests.mapNotNull { it.taskPath }.toSet()

        return buildString {
            if (query.isNotEmpty() && tasks.isEmpty()) {
                appendLine("No tasks match prefix '$query'.")
            } else {
                if (result.taskOutputCapturingFailed) {
                    appendLine("WARNING: Task output capturing failed for this build. Task outputs may be missing or incomplete.")
                    appendLine()
                }
                val originsNote = result.notReportedNote(GradleFeature.TASK_ORIGIN)
                val origins = if (result.taskOriginAggregation.isEmpty()) "" else buildString {
                    appendLine()
                    if (originsNote != null) {
                        appendLine("Task Origins: $originsNote")
                    } else {
                        appendLine("Task Origins:")
                        result.taskOriginAggregation.forEach { (plugin, count) -> appendLine("  $plugin: $count") }
                    }
                }
                // The origins list grows with the build's plugins, so the page gives up its room.
                val pageBytes = args.pageBytes.let { if (it == Int.MAX_VALUE) it else it - origins.utf8Size() }

                appendLine("Task Path | Outcome | Duration")
                val paged = paginate(tasks, args.pagination.fromStart(), "tasks", maxBytes = pageBytes) { task ->
                    "${task.path}${task.provenance?.let { " ($it)" } ?: ""} | ${task.outcome} | ${task.duration}"
                }
                append(paged)
                append(origins)

                if (tasks.any { it.path in tasksWithTests }) {
                    appendLine()
                    appendLine("Some of these tasks ran tests.")
                }
            }
            appendLine("\nSee query_build(kind='CONSOLE', buildId='${result.id}') for full logs.")
        }
    }

    internal fun getFailuresOutput(build: Build, args: QueryBuildArgs): String {
        val allFailures = if (build is FinishedBuild) build.allFailures else build.allTestFailures
        val query = args.query

        if (!query.isNullOrEmpty()) {
            val failure = allFailures.entries.firstOrNull { it.key.id == query }?.value
            if (failure != null) {
                return args.pageItem(buildString {
                    failure.writeFailureTree(this)
                    appendLine("\nSee query_build(kind='CONSOLE', buildId='${build.id}') for full logs.")
                })
            } else {
                return "No failure with ID $query found.\nSee query_build(kind='CONSOLE', buildId='${build.id}') for full logs."
            }
        }

        val failuresList = allFailures.toList()

        return buildString {
            appendLine("Id | Message")
            val paged = paginate(failuresList, args.pagination.fromStart(), "failures", maxBytes = args.pageBytes) { (id, failure) ->
                "${id.id} : ${failure.message}"
            }
            append(paged)
            if (build.isRunning && allFailures.isEmpty()) {
                appendLine("No failures found yet. The build is still running.")
            }
            appendLine("\nSee query_build(kind='CONSOLE', buildId='${build.id}') for full logs.")
        }
    }

    internal fun getProblemsOutput(build: Build, args: QueryBuildArgs): String {
        val query = args.query

        if (!query.isNullOrEmpty()) {
            val problem = build.problems.firstOrNull { p -> p.definition.id.id == query }
            if (problem != null) {
                return args.pageItem(buildString {
                    append(problem.definition.id.id)
                    if (problem.definition.displayName != null) {
                        appendLine(": ${problem.definition.displayName}")
                    } else {
                        appendLine()
                    }

                    if (problem.definition.documentationLink != null) {
                        appendLine("Documentation: ${problem.definition.documentationLink}")
                    }

                    appendLine("Occurrences: ${problem.numberOfOccurrences}")
                    problem.occurences.forEach { o ->
                        append("  Locations: ")
                        appendLine(o.originLocations)
                        if (o.details != null) {
                            if (o.details.contains("\n")) {
                                appendLine("  Details: \n${o.details.prependIndent("    ")}")
                            } else {
                                appendLine("  Details: ${o.details}")
                            }
                        }

                        if (o.contextualLocations.isNotEmpty()) {
                            appendLine("  Contextual Locations: ")
                            o.contextualLocations.forEach { l -> appendLine("    $l") }
                        }

                        if (o.potentialSolutions.isNotEmpty()) {
                            appendLine("  Potential Solutions: ")
                            o.potentialSolutions.forEach { s -> appendLine("    $s") }
                        }
                    }
                    appendLine("\nSee query_build(kind='CONSOLE', buildId='${build.id}') for full logs.")
                })
            } else {
                return "No problem with ID $query found.\nSee query_build(kind='CONSOLE', buildId='${build.id}') for full logs."
            }
        }

        build.notReportedNote(GradleFeature.PROBLEMS)?.let { note ->
            return "$note $PROBLEMS_ELSEWHERE\n\nSee query_build(kind='CONSOLE', buildId='${build.id}') for full logs."
        }

        val sortedProblems = build.problems.sortedBy { it.definition.severity }

        return buildString {
            appendLine("Severity | Id | Display Name | Occurrences")
            val paged = paginate(sortedProblems, args.pagination.fromStart(), "problems", maxBytes = args.pageBytes) { problem ->
                "${problem.definition.severity} | ${problem.definition.id.id} | ${problem.definition.displayName ?: "N/A"} | ${problem.numberOfOccurrences}"
            }
            append(paged)
            appendLine("\nSee query_build(kind='CONSOLE', buildId='${build.id}') for full logs.")
        }
    }

    internal fun getConsoleOutput(build: Build, args: QueryBuildArgs): String {
        val output = build.consoleOutput.toString()
        val query = args.query

        if (!query.isNullOrEmpty()) {
            val regex = query.toRegex()
            val matchingLines = mutableListOf<String>()
            val pagination = args.pagination.fromStart()
            val limit = pagination.limit
            val offset = pagination.offset

            var scanPos = 0
            var lineNum = 1
            while (scanPos < output.length) {
                val lineEnd = output.indexOf('\n', scanPos).let { if (it == -1) output.length else it }
                val line = output.substring(scanPos, lineEnd)
                if (regex.containsMatchIn(line)) {
                    matchingLines.add("$lineNum: $line")
                }
                scanPos = lineEnd + 1
                lineNum++
            }

            val pagedLines = matchingLines.drop(offset).take(limit)
            val hasMore = offset + limit < matchingLines.size
            return paginate(pagedLines, pagination, "matched lines", total = matchingLines.size, isAlreadyPaged = true, hasMore = hasMore, maxBytes = args.pageBytes, cutHint = CONSOLE_CUT_HINT)
        }

        if (args.outputFile != null) return output.removeSuffix("\n")

        // The console ends with a newline, which starts no line of its own. Lines are walked by index,
        // since a console can run to tens of megabytes.
        val contentEnd = if (output.endsWith('\n')) output.length - 1 else output.length
        val total = output.count { it == '\n' } + if (output.isEmpty() || output.last() == '\n') 0 else 1
        if (total == 0) return "No lines found."

        val offset = args.pagination.offset
        val limit = args.pagination.fromStart().limit
        if (offset != null && offset >= total) return "No lines found at the requested offset. Total lines: $total."

        val window = ArrayDeque<String>()
        var bytes = 0
        // The line as the page shows it, cut when it alone passes the page, or null when it doesn't fit after the lines already taken.
        fun withinBudget(line: String): String? {
            val size = line.utf8Size()
            if (window.isEmpty()) {
                bytes = size
                return if (size > MAX_TEXT_PAGE_BYTES) cutLine(line, MAX_TEXT_PAGE_BYTES, CONSOLE_CUT_HINT) else line
            }
            if (bytes + size + 1 > MAX_TEXT_PAGE_BYTES) return null
            bytes += size + 1
            return line
        }

        val start: Int
        if (offset == null) {
            var lineEnd = contentEnd
            while (window.size < limit && window.size < total) {
                val lineStart = output.lastIndexOf('\n', lineEnd - 1) + 1
                val line = withinBudget(output.substring(lineStart, lineEnd)) ?: break
                window.addFirst(line)
                lineEnd = lineStart - 1
            }
            start = total - window.size
        } else {
            var lineStart = 0
            repeat(offset) { lineStart = output.indexOf('\n', lineStart) + 1 }
            while (window.size < limit && offset + window.size < total) {
                val lineEnd = output.indexOf('\n', lineStart).takeIf { it >= 0 } ?: contentEnd
                val line = withinBudget(output.substring(lineStart, lineEnd)) ?: break
                window.addLast(line)
                lineStart = lineEnd + 1
            }
            start = offset
        }
        val end = start + window.size

        val cutByBudget = window.size < limit && (if (offset == null) start > 0 else end < total)
        val hintLimit = if (cutByBudget && limit == Int.MAX_VALUE) window.size else limit
        return buildString {
            append(window.joinToString("\n"))
            appendLine()
            appendLine("---")
            appendLine("Pagination: Showing lines ${start + 1} to $end of $total.")
            if (cutByBudget) appendLine(PAGE_SIZE_NOTE)
            if (end < total) {
                appendLine("To see later lines, use: `offset=$end`, `limit=$hintLimit`.")
            }
            if (start > 0) {
                val earlierLimit = minOf(hintLimit, start)
                appendLine("To see earlier lines, use: `offset=${start - earlierLimit}`, `limit=$earlierLimit`.")
            }
            append("---")
        }
    }

    private fun getConsoleTail(build: Build, lines: Int = 5): String {
        val output = build.consoleOutput.toString()
        val tailLines = mutableListOf<String>()
        var pos = output.length
        if (pos > 0 && output[pos - 1] == '\n') pos-- // skip trailing newline
        while (tailLines.size < lines && pos >= 0) {
            val lineStart = if (pos == 0) 0 else output.lastIndexOf('\n', pos - 1) + 1
            tailLines.add(0, output.substring(lineStart, pos))
            pos = lineStart - 1
        }
        return tailLines.joinToString("\n")
    }

    private fun waitForMatch(build: Build, args: WaitBuildArgs): String? {
        val waitForRegex = args.waitFor?.toRegex()
        val waitForTask = args.waitForTask

        if (waitForRegex != null) {
            val console = build.consoleOutput.toString()
            if (waitForRegex.containsMatchIn(console)) return "Matched regex: ${args.waitFor}"
        }

        if (waitForTask != null) {
            if (build is RunningBuild && build.completedTaskPaths.contains(waitForTask)) return "Matched task: $waitForTask"
            if (build is FinishedBuild && build.taskResults.containsKey(waitForTask)) return "Matched task: $waitForTask"
        }

        return null
    }

    init {
        @OptIn(ExperimentalTime::class, ExperimentalUuidApi::class, ExperimentalCoroutinesApi::class)
    tool<QueryBuildArgs, String>(
        ToolNames.QUERY_BUILD,
        """
            |Reads a build run through this server, running or finished, by its Build ID, instead of parsing console output.
            |DASHBOARD (default) shows status, active tasks and recent failures; TASKS, TESTS, FAILURES and PROBLEMS list those and show one in detail; CONSOLE reads the console.
            |For a failed build, PROBLEMS is where to look before reading build files.
            |Run builds with `${ToolNames.GRADLE}`.
        """.trimMargin()
    ) { inputArgs, _ ->
        val args = if (inputArgs.outputFile != null) {
            inputArgs.copy(pagination = QueryPagination(offset = 0, limit = Int.MAX_VALUE))
        } else {
            inputArgs
        }

        val output = if (args.buildId == null) {
            getLatestBuildsOutput(args, false)
        } else {
            val build = buildResults.getBuild(args.buildId)
                ?: throw unknownBuildIdError(args.buildId)

            val rawOutput = when (args.kind) {
                QueryKind.DASHBOARD -> getDashboardOutput(build, args)
                QueryKind.CONSOLE -> getConsoleOutput(build, args)
                QueryKind.TASKS -> getTasksOutput(build, args)
                QueryKind.TESTS -> getTestsOutput(build, args)
                QueryKind.FAILURES -> getFailuresOutput(build, args)
                QueryKind.PROBLEMS -> getProblemsOutput(build, args)
            }

            if (args.kind == QueryKind.DASHBOARD) {
                rawOutput
            } else {
                buildString {
                    if (build is RunningBuild) {
                        appendLine("--- BUILD IN PROGRESS ---")
                    } else {
                        appendLine("--- BUILD FINISHED ---")
                    }
                    val header = when (args.kind) {
                        QueryKind.CONSOLE -> "--- Console Output ---"
                        QueryKind.TASKS -> "--- Tasks ---"
                        QueryKind.TESTS -> "--- Tests ---"
                        QueryKind.FAILURES -> "--- Failures ---"
                        QueryKind.PROBLEMS -> "--- Problems ---"
                        QueryKind.DASHBOARD -> ""
                    }
                    if (header.isNotEmpty()) {
                        appendLine(header)
                    }
                    appendLine(rawOutput)
                }
            }
        }

        ToolCallResult(
            if (args.outputFile != null) {
                try {
                    val path = Path(args.outputFile)
                    path.writeText(output)
                    val absolutePath = path.absolutePathString()
                    val charCount = output.length
                    val lineCount = output.lineSequence().count()
                    "Output written to $absolutePath ($charCount characters, $lineCount lines)"
                } catch (e: Exception) {
                    "Error writing to file ${args.outputFile}: ${e.message}"
                }
            } else {
                output
            }
        )
    }

    @OptIn(ExperimentalTime::class, ExperimentalUuidApi::class, ExperimentalCoroutinesApi::class)
    tool<WaitBuildArgs, String>(
        ToolNames.WAIT_BUILD,
        """
            |Waits for a background build started with `${ToolNames.GRADLE}` until it prints a line matching `waitFor`, completes `waitForTask`, or, with neither, finishes; at most `timeout` seconds.
            |Returns the end of the console. Read the rest of the build with `${ToolNames.QUERY_BUILD}`.
        """.trimMargin(),
        toolAnnotations = ToolAnnotations(readOnlyHint = true)
    ) { args, progressReporter ->
        var build = buildResults.getBuild(args.buildId)
            ?: throw unknownBuildIdError(args.buildId)

        val waitForRegex = args.waitFor?.toRegex()
        val waitForTask = args.waitForTask

        if (build is RunningBuild) {
            val runningBuild = build
            // Read before subscribing: the flows replay recent values, and only those numbered above these are new.
            // The console length comes first, so a line appended between the reads is still in the text re-checked when the build finishes.
            val consoleLengthBeforeCall = runningBuild.logBuffer.length
            val linesBeforeCall = runningBuild.lastLogLineSequence
            val tasksBeforeCall = runningBuild.lastCompletedTaskSequence

            val timeout = args.timeout.seconds.let { requested -> currentCallBound()?.coerceAtMost(requested) ?: requested }
            val waitResult = withTimeoutOrNull(timeout) {
                coroutineScope {
                    val progressJob = launch(Dispatchers.Default) {
                        runningBuild.progressTracker.progress.collectLatest { p ->
                            progressReporter.report(p.progress, 1.0, p.message)
                        }
                    }

                    val regexJob = if (waitForRegex != null) async {
                        if (!args.afterCall && waitForRegex.containsMatchIn(runningBuild.consoleOutput.toString())) {
                            return@async true
                        }
                        runningBuild.logLines.firstOrNull { line ->
                            (!args.afterCall || line.sequence > linesBeforeCall) && waitForRegex.containsMatchIn(line.value)
                        } != null
                    } else null

                    val taskJob = if (waitForTask != null) async {
                        if (!args.afterCall && runningBuild.completedTaskPaths.contains(waitForTask)) {
                            return@async true
                        }
                        runningBuild.completingTasks.firstOrNull { task ->
                            (!args.afterCall || task.sequence > tasksBeforeCall) && task.value == waitForTask
                        } != null
                    } else null

                    val finishJob = async { runningBuild.awaitFinished() }

                    try {
                        select<Boolean> {
                            regexJob?.onAwait { it }
                            taskJob?.onAwait { it }
                            finishJob.onAwait {
                                if (waitForRegex != null || waitForTask != null) {
                                    val finalMatched = if (waitForRegex != null) {
                                        val console = runningBuild.consoleOutput.toString()
                                        waitForRegex.containsMatchIn(if (args.afterCall) console.substring(consoleLengthBeforeCall) else console)
                                    } else if (args.afterCall) {
                                        (runningBuild.lastCompletionSequence(waitForTask!!) ?: 0) > tasksBeforeCall
                                    } else {
                                        runningBuild.completedTaskPaths.contains(waitForTask)
                                    }

                                    if (!finalMatched) {
                                        val condition = if (waitForRegex != null) "matching regex: ${args.waitFor}" else "completing task: ${args.waitForTask}"
                                        throw RuntimeException("Build finished without $condition")
                                    }
                                    true
                                } else {
                                    true
                                }
                            }
                        }
                    } finally {
                        regexJob?.cancel()
                        taskJob?.cancel()
                        finishJob.cancel()
                        progressJob.cancelAndJoin()
                    }
                }
            }
            if (waitResult == null) {
                return@tool ToolCallResult("Wait timed out after $timeout. Current console tail:\n\n" + getConsoleTail(build) + "\n\nSee query_build(kind='CONSOLE', buildId='${args.buildId}') for full logs.")
            }
            build = buildResults.getBuild(args.buildId)!!
        } else {
            // Already finished, check condition
            if (waitForRegex != null || waitForTask != null) {
                val match = waitForMatch(build, args)
                if (match == null) {
                    val condition = if (waitForRegex != null) "matching regex: ${args.waitFor}" else "completing task: ${args.waitForTask}"
                    throw RuntimeException("Build already finished without $condition")
                }
            }
        }

        ToolCallResult(buildString {
            if (build is RunningBuild) {
                appendLine("Wait condition met. Build is still running.")
            } else {
                appendLine("Build finished with outcome: ${(build as FinishedBuild).outcome.javaClass.simpleName}")
            }
            appendLine("Console Tail:")
            appendLine(getConsoleTail(build))
            appendLine("\nSee query_build(kind='CONSOLE', buildId='${args.buildId}') for full logs.")
        })
    }
    }
}
