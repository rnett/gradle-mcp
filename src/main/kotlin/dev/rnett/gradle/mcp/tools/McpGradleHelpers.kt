package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.gradle.BuildId
import dev.rnett.gradle.mcp.gradle.GradleInvocationArguments
import dev.rnett.gradle.mcp.gradle.GradleProvider
import dev.rnett.gradle.mcp.gradle.build.FinishedBuild
import dev.rnett.gradle.mcp.gradle.build.awaitFinishedStoppingOnCancel
import kotlinx.coroutines.FlowPreview

@OptIn(FlowPreview::class)
context(progressReporter: ProgressReporter)
suspend inline fun GradleProvider.doBuild(
    projectRoot: GradleProjectRootInput,
    invocationArgs: GradleInvocationArguments
): FinishedBuild {
    progressReporter.report(0.0, 1.0, "Starting Gradle build...")
    val root = projectRoot.resolve()
    val running = runBuild(
        root,
        invocationArgs.withInitScript(InitScriptNames.TASK_OUT).withInitScript(InitScriptNames.CC_REPORT),
        stdoutLineHandler = { /* captured via RunningBuild.consoleOutput */ },
        stderrLineHandler = { /* captured via RunningBuild.consoleOutput */ },
        progress = progressReporter
    )
    return running.awaitFinishedStoppingOnCancel()
}

fun unknownBuildIdError(id: BuildId) = IllegalArgumentException(
    "No build has the ID $id. A finished build is dropped an hour after it was last read, and no build survives a restart of the server. " +
        "Run the build again, or call `${ToolNames.QUERY_BUILD}` without a `buildId` to list the builds this server has."
)
