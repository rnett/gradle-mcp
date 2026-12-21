package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.gradle.BuildId
import dev.rnett.gradle.mcp.gradle.GradleInvocationArguments
import dev.rnett.gradle.mcp.gradle.GradleProvider
import dev.rnett.gradle.mcp.gradle.build.Build
import dev.rnett.gradle.mcp.gradle.build.awaitFinishedStoppingOnCancel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration

/**
 * Runs a build in the foreground and waits for it, stopping it if the call is cancelled.
 * With a [handOffAfter], a build still running then is returned as a [dev.rnett.gradle.mcp.gradle.build.RunningBuild] and left running.
 */
@OptIn(FlowPreview::class)
context(progressReporter: ProgressReporter)
suspend inline fun GradleProvider.doBuild(
    projectRoot: GradleProjectRootInput,
    invocationArgs: GradleInvocationArguments,
    handOffAfter: Duration?
): Build {
    progressReporter.report(0.0, 1.0, "Starting Gradle build...")
    val root = projectRoot.resolve()
    val running = runBuild(
        root,
        invocationArgs.withInitScript(InitScriptNames.TASK_OUT).withInitScript(InitScriptNames.CC_REPORT),
        stdoutLineHandler = { /* captured via RunningBuild.consoleOutput */ },
        stderrLineHandler = { /* captured via RunningBuild.consoleOutput */ },
        progress = progressReporter
    )
    return running.awaitFinishedStoppingOnCancel(handOffAfter) ?: running
}

/**
 * Runs [block] with a reporter that adds [hint] to every progress message once [after] has passed.
 * The hint is also reported as soon as [after] passes, with the last progress, so it shows while the work is quiet.
 */
suspend fun <T> ProgressReporter.withHintAfter(after: Duration, hint: String, block: suspend (ProgressReporter) -> T): T = coroutineScope {
    val outer = this@withHintAfter
    // Reports arrive from Gradle's listener threads while the timer fires on another.
    val last = AtomicReference(Triple<Double, Double?, String?>(0.0, null, null))
    val isHintDue = AtomicBoolean(false)
    fun withHint(message: String?) = if (message == null) hint else "$message — $hint"

    val reporter = ProgressReporter { progress, total, message ->
        last.set(Triple(progress, total, message))
        outer.report(progress, total, if (isHintDue.get()) withHint(message) else message)
    }
    val timer = launch {
        delay(after)
        isHintDue.set(true)
        val (progress, total, message) = last.get()
        // The protocol requires progress values to increase, so a client holding to it would drop a plain repeat.
        outer.report(Math.nextUp(progress), total, withHint(message))
    }
    try {
        block(reporter)
    } finally {
        timer.cancel()
    }
}

/** The result of a foreground call whose build is still running when the call has to return. */
fun handedOffBuildMessage(id: BuildId, captureTaskOutput: String?): String = handedOffMessage(
    id,
    "The build",
    if (captureTaskOutput != null) {
        "read $captureTaskOutput's output with `${ToolNames.QUERY_BUILD}(buildId=\"$id\", kind=\"TASKS\", query=\"$captureTaskOutput\")`."
    } else {
        "read its summary with `${ToolNames.QUERY_BUILD}(buildId=\"$id\")`."
    }
)

/**
 * The result of a call whose own Gradle run, named by [run], is still running when the call has to return.
 * [then] says what the agent does once the run has finished.
 */
fun handedOffMessage(id: BuildId, run: String, then: String): String = buildString {
    appendLine("Gradle MCP Build ID: $id")
    appendLine("$run is still running and carries on in the background, since the client may end a call that runs longer.")
    append("Wait for it with `${ToolNames.WAIT_BUILD}(buildId=\"$id\")`, then $then")
}

fun unknownBuildIdError(id: BuildId) = IllegalArgumentException(
    "No build has the ID $id. A finished build is dropped an hour after it was last read, and no build survives a restart of the server. " +
        "Run the build again, or call `${ToolNames.QUERY_BUILD}` without a `buildId` to list the builds this server has."
)
