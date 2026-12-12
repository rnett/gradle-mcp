package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.BuildConfig
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.gradle.BuildId
import dev.rnett.gradle.mcp.gradle.BundledJarProvider
import dev.rnett.gradle.mcp.gradle.EnvSource
import dev.rnett.gradle.mcp.gradle.GradleProvider
import dev.rnett.gradle.mcp.gradle.build.BoundedWait
import dev.rnett.gradle.mcp.mcp.McpServerComponent
import dev.rnett.gradle.mcp.mcp.ToolCallResult
import dev.rnett.gradle.mcp.mcp.currentCallBound
import dev.rnett.gradle.mcp.repl.ReplEnvironmentService
import dev.rnett.gradle.mcp.repl.ReplManager
import dev.rnett.gradle.mcp.repl.ReplResponse
import dev.rnett.gradle.mcp.repl.ReplSessionBusyException
import dev.rnett.gradle.mcp.repl.ReplSnippetStoppedException
import dev.rnett.gradle.mcp.repl.ReplStartException
import dev.rnett.gradle.mcp.runCatchingExceptCancellation
import dev.rnett.gradle.mcp.shortRandomId
import dev.rnett.gradle.mcp.utils.EnvProvider
import dev.rnett.gradle.mcp.utils.mergeEnvironment
import io.github.smiley4.schemakenerator.core.annotations.Description
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ContentBlock
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import kotlin.io.path.absolutePathString
import kotlin.time.ExperimentalTime

class ReplTools(
    val gradle: GradleProvider,
    val replManager: ReplManager,
    val replEnvironmentService: ReplEnvironmentService,
    private val envProvider: EnvProvider,
    private val bundledJarProvider: BundledJarProvider
) : McpServerComponent("REPL Tools", "Tools for interacting with a Kotlin REPL session.") {
    companion object {
        val LOGGER = LoggerFactory.getLogger(ReplTools::class.java)!!
    }

    @Serializable
    enum class ReplCommand {
        start,
        stop,
        run
    }

    @Serializable
    data class ReplArgs(
        @Description("`start` begins a session on `projectPath` and `sourceSet` and returns its ID; given a `sessionId`, it replaces that session under the same ID, which picks up changed project sources. `run` executes `code` in the session, whose variables, functions and imports persist from runs that succeed. `stop` ends the session and frees its JVM.")
        val command: ReplCommand,
        @Description("The ID `start` returned. Required for `run` and `stop`; leave it out of `start` to begin a new session. Only IDs the server returned are accepted.")
        val sessionId: String? = null,
        val projectRoot: GradleProjectRootInput = GradleProjectRootInput.DEFAULT,
        @Description("Gradle project path, such as `:app`. Required for `start`.")
        val projectPath: String? = null,
        @Description("A JVM source set, such as `main`, `test` or `jvmTest`. Required for `start`.")
        val sourceSet: String? = null,
        @Description("Maven coordinates (`group:artifact:version`) added to the session's classpath.")
        val additionalDependencies: List<String> = emptyList(),
        @Description("Environment variables for the session's JVM, added to those from `envSource`.")
        val env: Map<String, String> = emptyMap(),
        @Description("Where the session's JVM gets its base environment variables. Defaults to `INHERIT`.")
        val envSource: EnvSource = EnvSource.INHERIT,
        @Description("Annotations to opt in to, such as `kotlinx.coroutines.ExperimentalCoroutinesApi`.")
        val optIn: List<String> = emptyList(),
        @Description("The Kotlin snippet to execute. Required for `run`. It compiles with the project's compiler plugins but not its annotation processors (KSP, kapt or Java), so a class it declares gets no generated code; put such a class, like a Room entity, a Dagger component or a Moshi `@JsonClass`, in the project's sources and call `start` with the session's ID to pick it up.")
        val code: String? = null,
        @Description("From Kotlin 2.3.20, a snippet can't use anything an earlier snippet declared with a value class in its signature, such as a function taking Compose's `Color` or `Dp`, or a `val` holding a `Duration`: it fails with `NoSuchMethodError` on a mangled name. `start` works around it by default with a small compiler plugin, which on Kotlin 2.2 also stops Compose's compiler crashing on a call to a constructor an earlier snippet declared. Set to `false` if `start` reports `ValueClassFixRegistrar` failing to load, or snippets fail inside `ValueClassFixIrExtension`.")
        val valueClassFix: Boolean = true
    )

    init {
        @OptIn(ExperimentalTime::class)
    tool<ReplArgs, CallToolResult>(
        ToolNames.REPL,
        """
            |Runs Kotlin snippets against one source set's classes and dependencies in a separate JVM, to see what code actually does: call a function on real input, probe state, try an API or render Compose UI.
            |To learn an API's shape or signature, read its source with `${ToolNames.SEARCH_DEPENDENCY_SOURCES}` or `${ToolNames.READ_DEPENDENCY_SOURCES}` instead; that needs no JVM.
            |Each session is known by the ID `start` returns, so agents sharing the server each keep their own. A session runs one snippet at a time, so snippets side by side need a second session. A session idle for 15 minutes ends, and `start` with its ID brings it back.
            |When the client would end a `start` before the session's Gradle build finishes, the build carries on in the background and the call returns its Build ID, to wait on with `${ToolNames.WAIT_BUILD}` before calling `start` again.
        """.trimMargin()
    ) { args, progressReporter ->
        val result = when (args.command) {
            ReplCommand.start -> startRepl(args, progressReporter)
            ReplCommand.stop -> stopRepl(args)
            ReplCommand.run -> with(progressReporter) { runRepl(args) }
        }
        ToolCallResult(result)
    }
    }

    private fun missingSessionId(command: ReplCommand) = CallToolResult(
        listOf(TextContent("`sessionId` is required for '$command'. Pass the ID `start` returned.")),
        isError = true
    )

    private fun unknownSessionId(sessionId: String) = CallToolResult(
        listOf(TextContent("No REPL session has ID $sessionId. Call `start` without a `sessionId` to begin a new session.")),
        isError = true
    )

    override suspend fun close() {
        replManager.closeAll()
    }

    private suspend fun startRepl(args: ReplArgs, progressReporter: ProgressReporter): CallToolResult {
        val projectPath = args.projectPath
        val sourceSet = args.sourceSet
        if (projectPath == null || sourceSet == null) {
            return CallToolResult(listOf(TextContent("projectPath and sourceSet are required for 'start' command")), isError = true)
        }
        // Restarting only ever reuses an ID the server minted, so an agent can't name a session or revive a stopped one.
        if (args.sessionId != null && replManager.getSession(args.sessionId) == null) {
            return unknownSessionId(args.sessionId)
        }

        val projectRoot = args.projectRoot.resolve()

        val resolved = runCatchingExceptCancellation {
            with(progressReporter) {
                replEnvironmentService.resolveReplEnvironment(
                    projectRoot,
                    projectPath,
                    sourceSet,
                    args.additionalDependencies,
                    handOffAfter = currentCallBound()
                )
            }
        }.getOrElse { e ->
            return CallToolResult(listOf(TextContent(e.message ?: "Failed to resolve REPL environment")), isError = true)
        }
        val envResult = when (resolved) {
            is BoundedWait.Finished -> resolved.value
            is BoundedWait.HandedOff -> return CallToolResult(listOf(TextContent(handedOffStartMessage(resolved.buildId, args.sessionId))))
        }

        val sessionId = args.sessionId ?: shortRandomId("s-")

        val baseEnv = when (args.envSource) {
            EnvSource.NONE -> emptyMap()
            EnvSource.INHERIT -> envProvider.getInheritedEnvironment()
            EnvSource.SHELL -> envProvider.getShellEnvironment()
        }

        val mergedEnv = mergeEnvironment(baseEnv, args.env)
        val optInArgs = args.optIn.map { "-opt-in=$it" }

        val config = envResult.config.copy(
            env = mergedEnv,
            compilerArgs = envResult.config.compilerArgs + optInArgs,
            valueClassFixPlugin = if (args.valueClassFix) bundledJarProvider.extractJar(BuildConfig.REPL_VALUE_CLASS_FIX_JAR).absolutePathString() else null
        )

        val started = try {
            replManager.startSession(sessionId, config, envResult.javaExecutable, envResult.workerClasspath)
        } catch (e: ReplStartException) {
            return CallToolResult(listOf(TextContent(e.message ?: "The REPL worker failed to start")), isError = true)
        }
        val verb = if (args.sessionId == null) "started" else "restarted"
        val contents = mutableListOf<ContentBlock>(TextContent("REPL session $verb with ID: $sessionId"))
        if (started.setupDiagnostics.isNotEmpty()) {
            contents += TextContent("Kotlin's compiler reported while setting up:\n" + started.setupDiagnostics.joinToString("\n"))
        }
        return CallToolResult(contents)
    }

    private fun handedOffStartMessage(id: BuildId, sessionId: String?): String = handedOffMessage(
        id,
        "The session's Gradle build",
        if (sessionId == null) {
            "call `start` again, which Gradle's caches make quick. No session was started."
        } else {
            "call `start` with `sessionId=\"$sessionId\"` again, which Gradle's caches make quick. Until then the session runs on unchanged."
        }
    )

    private suspend fun stopRepl(args: ReplArgs): CallToolResult {
        val sessionId = args.sessionId ?: return missingSessionId(ReplCommand.stop)
        if (replManager.getSession(sessionId) == null) return unknownSessionId(sessionId)
        replManager.terminateSession(sessionId)
        return CallToolResult(listOf(TextContent("REPL session stopped.")))
    }

    context(progress: ProgressReporter)
    private suspend fun runRepl(args: ReplArgs): CallToolResult {
        val sessionId = args.sessionId ?: return missingSessionId(ReplCommand.run)
        if (args.code == null) {
            return CallToolResult(listOf(TextContent("code is required for 'run' command")), isError = true)
        }
        if (replManager.getSession(sessionId) == null) return unknownSessionId(sessionId)

        val result = ReplResultCollector()

        fun appendOutput(prefix: String, data: String) {
            result.addText(buildString {
                data.lineSequence().forEach { line ->
                    if (line.isNotEmpty()) {
                        append(prefix).append(": ").appendLine(line)
                    } else {
                        appendLine()
                    }
                }
            })
        }

        fun handleData(data: ReplResponse.Data) {
            if (data.mime.startsWith("image/")) {
                result.addImage(ImageContent(data.value, data.mime))
            } else {
                result.addText(data.value)
            }
        }

        var isError = false
        try {
            replManager.runSnippet(sessionId, args.code, stopAfter = currentCallBound()).collect {
                when (it) {
                    is ReplResponse.Output.Stdout -> appendOutput("STDOUT", it.data)
                    is ReplResponse.Output.Stderr -> appendOutput("STDERR", it.data)
                    is ReplResponse.Data -> handleData(it)
                    is ReplResponse.Result.Success -> {
                        if (it.data.mime != "text/plain") {
                            handleData(it.data)
                        } else if (it.data.value.isNotBlank()) {
                            result.addText(it.data.value)
                        }
                    }

                    is ReplResponse.Result.CompilationError -> {
                        isError = true
                        result.addText("\n\nCompilation Error:\n${it.message}${it.location?.let { location -> " at $location" } ?: ""}\n")
                    }

                    is ReplResponse.Result.RuntimeError -> {
                        isError = true
                        result.addText("\n\nRuntime Error: ${it.message}${it.stackTrace?.let { "\n$it" } ?: ""}\n")
                    }


                    is ReplResponse.Result.InternalError -> {
                        isError = true
                        LOGGER.error("Internal error from REPL worker: {} with stack trace {}", it.message, it.stackTrace)
                        result.addText("\n\nInternal Error: ${it.message}\n")
                    }

                    is ReplResponse.Logging, is ReplResponse.Ready -> {
                        // handled in manager
                    }
                }
            }
        } catch (e: ReplSessionBusyException) {
            return CallToolResult(listOf(TextContent(e.message!!)), isError = true)
        } catch (e: ReplSnippetStoppedException) {
            // What the snippet printed before it was stopped stays in the result, as for a snippet that throws.
            result.addText("\n\n${e.message}\n")
            return CallToolResult(result.build(), isError = true)
        }
        return CallToolResult(result.build(), isError = isError)
    }
}
