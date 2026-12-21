package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.gradle.BuildId
import dev.rnett.gradle.mcp.gradle.GradleInvocationArguments
import dev.rnett.gradle.mcp.gradle.GradleProvider
import dev.rnett.gradle.mcp.gradle.build.Build
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import dev.rnett.gradle.mcp.gradle.build.FinishedBuild
import dev.rnett.gradle.mcp.gradle.build.RunningBuild
import dev.rnett.gradle.mcp.mcp.McpServerComponent
import dev.rnett.gradle.mcp.mcp.ToolCallResult
import dev.rnett.gradle.mcp.mcp.currentCallBound
import io.github.smiley4.schemakenerator.core.annotations.Description
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime

class GradleExecutionTools(
    val gradleProvider: GradleProvider,
) : McpServerComponent("Execution Tools", "Tools for executing Gradle tasks and running tests.") {
    companion object {
        private const val TASK_OUTPUT_MAX_LINES = 100
        private val TASK_OUTPUT_HINT_AFTER = 10.seconds
        private const val TASK_OUTPUT_HINT =
            "`captureTaskOutput` returns only once the build ends; run a task that doesn't end, such as `run`, with `background`."
    }

    override suspend fun close() {
        gradleProvider.close()
    }

    @Serializable
    data class GradleExecuteArgs(
        val projectRoot: GradleProjectRootInput = GradleProjectRootInput.DEFAULT,
        @Description("The Gradle command line, as arguments: `:task` runs it in the root project, `task` in every project, `:app:task` in `:app`. Required unless stopping a build.")
        val commandLine: List<String>? = null,
        @Description("Returns the Build ID at once and runs the build in the background, for servers, parallel work and long builds.")
        val background: Boolean = false,
        @Description("Stops the running background build with this Build ID; every other argument is ignored.")
        val stopBuildId: BuildId? = null,
        @Description("Returns one task's own output, by task path, instead of the build summary. Test results come from `${ToolNames.QUERY_BUILD}` with kind `TESTS`.")
        val captureTaskOutput: String? = null,
        @Description("Additional advanced invocation arguments for the Gradle process.")
        val invocationArguments: GradleInvocationArguments = GradleInvocationArguments.DEFAULT
    )

    init {
        @OptIn(ExperimentalTime::class)
    tool<GradleExecuteArgs, String>(
        ToolNames.GRADLE,
        """
            |Runs a Gradle command line in the project, in place of `./gradlew`.
            |A build runs in the foreground by default, reporting progress and ending with a summary that leads with its Build ID; `background` is for servers, parallel work and long builds.
            |A foreground build stops if its call is cancelled, which some clients do on their own after a minute or a few, so run a build that may take longer in the background.
            |When the client would end the call before the build finishes, the build carries on in the background and the call returns its Build ID.
            |With the Build ID, `${ToolNames.QUERY_BUILD}` reads the build's tasks, tests, failures, problems and console, and `${ToolNames.WAIT_BUILD}` waits on a background build.
            |Prefer `--rerun`, which reruns the task it follows, to `--rerun-tasks`, which reruns every task, included builds too.
            |To read Gradle's own source, use `${ToolNames.READ_DEPENDENCY_SOURCES}` or `${ToolNames.SEARCH_DEPENDENCY_SOURCES}` with `gradleOwnSource`.
        """.trimMargin()
    ) { it, progressReporter ->
        if (it.stopBuildId != null) {
            val build = when (val found = gradleProvider.buildManager.getBuild(it.stopBuildId)) {
                null -> throw unknownBuildIdError(it.stopBuildId)
                is RunningBuild -> found
                else -> throw IllegalArgumentException("Build ${it.stopBuildId} has already finished, so there is nothing to stop.")
            }
            build.stop()
            return@tool ToolCallResult("Build ${it.stopBuildId} stopped")
        }

        val commandLine = it.commandLine
            ?: throw IllegalArgumentException("commandLine is required when not stopping a build.")

        val invocationArgs = it.invocationArguments.copy(additionalArguments = commandLine + it.invocationArguments.additionalArguments)

        if (it.background) {
            progressReporter.report(0.0, 1.0, "Starting background Gradle build...")
            val root = it.projectRoot.resolve()

            @OptIn(kotlinx.coroutines.FlowPreview::class)
            val running = gradleProvider.runBuild(
                root,
                invocationArgs.withInitScript(InitScriptNames.TASK_OUT).withInitScript(InitScriptNames.CC_REPORT)
            )
            return@tool ToolCallResult(running.id.toString())
        } else {
            val runForeground: suspend (ProgressReporter) -> Build = { reporter ->
                with(reporter) {
                    gradleProvider.doBuild(
                        it.projectRoot,
                        invocationArgs,
                        handOffAfter = currentCallBound()
                    )
                }
            }
            val build = if (it.captureTaskOutput != null) {
                progressReporter.withHintAfter(TASK_OUTPUT_HINT_AFTER, TASK_OUTPUT_HINT, runForeground)
            } else {
                runForeground(progressReporter)
            }
            val finished = when (build) {
                is FinishedBuild -> build
                is RunningBuild -> return@tool ToolCallResult(handedOffBuildMessage(build.id, it.captureTaskOutput))
            }

            val isSpecial = finished.args.isHelp || finished.args.isVersion
            val isError = finished.outcome !is BuildOutcome.Success && !isSpecial

            if (isSpecial) {
                return@tool ToolCallResult(finished.toOutputString(), isError)
            }

            if (it.captureTaskOutput != null) {
                return@tool ToolCallResult(buildString {
                    val taskOut = finished.getTaskOutput(it.captureTaskOutput, true)
                    // A captured response leads with the build identity so the output can be correlated
                    // with the build that produced it, regardless of which content branch renders.
                    if (taskOut != null) {
                        appendLine("Gradle MCP Build ID: ${finished.id}")
                        appendLine()
                    }
                    if (finished.taskOutputCapturingFailed) {
                        appendLine("Task output capturing failed. Task output may be incomplete or interleaved with other tasks.\n")
                    }
                    if (taskOut != null) {
                        val lines = taskOut.lines()
                        val taskQuery = "`${ToolNames.QUERY_BUILD}(buildId=\"${finished.id}\", kind=\"TASKS\", query=\"${it.captureTaskOutput}\")`"
                        // The lines nearest the end, as many of the last TASK_OUTPUT_MAX_LINES as fit on a page.
                        val tail = takeLinesWithin(lines.asReversed().asSequence().take(TASK_OUTPUT_MAX_LINES), MAX_TEXT_PAGE_BYTES).asReversed()
                            .ifEmpty { listOf(cutLine(lines.last(), MAX_TEXT_PAGE_BYTES, " Use $taskQuery for the whole task output.")) }
                        if (tail.size < lines.size) {
                            val reason = if (tail.size == TASK_OUTPUT_MAX_LINES) "" else " to stay under 10 KB"
                            appendLine("... (Task output truncated to last ${tail.size} ${if (tail.size == 1) "line" else "lines"}$reason. Use $taskQuery for the full task output or use `${ToolNames.QUERY_BUILD}(buildId=\"${finished.id}\", kind=\"CONSOLE\")` for the full console output)")
                            appendLine()
                        }
                        append(tail.joinToString("\n"))
                    } else {
                        val executedTasks = finished.taskResults.keys + finished.taskOutputs.keys
                        val status = if (finished.activeOperations.contains(it.captureTaskOutput)) "currently running"
                        else if (executedTasks.contains(it.captureTaskOutput)) "executed but output not captured"
                        else "not found in executed tasks"

                        appendLine("Task output for ${it.captureTaskOutput} $status.")
                        val captureTaskOutput = it.captureTaskOutput
                        if (status == "currently running" || (status == "not found in executed tasks" && (commandLine.contains(captureTaskOutput) || commandLine.any { it.endsWith(captureTaskOutput) })))
                        {
                            appendLine("If this is a long-running task like `run`, it will not appear in the finished task list as it never completes.")
                        }
                        appendLine()
                        appendLine("Build result summary:")
                        append(finished.toOutputString())
                    }
                }, isError)
            }

            return@tool ToolCallResult(finished.toOutputString(), isError)
        }
    }
    }
}
