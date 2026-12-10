package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.repl.api.GlobalResponder
import dev.rnett.gradle.mcp.repl.api.Responder
import org.jetbrains.kotlin.cli.common.messages.CompilerMessageLocation
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.fir.extensions.FirReplHistoryProvider
import org.jetbrains.kotlin.fir.symbols.impl.FirReplSnippetSymbol
import org.jetbrains.kotlin.scripting.compiler.plugin.impl.K2ReplCompiler
import org.jetbrains.kotlin.scripting.compiler.plugin.impl.ScriptDiagnosticsMessageCollector
import org.jetbrains.kotlin.scripting.compiler.plugin.services.firReplHistoryProvider
import org.jetbrains.kotlin.scripting.compiler.plugin.services.isReplSnippetSource
import java.io.File
import java.net.URL
import java.net.URLClassLoader
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.cancellation.CancellationException
import kotlin.script.experimental.api.CompiledSnippet
import kotlin.script.experimental.api.ReplCompiler
import kotlin.script.experimental.api.ReplEvaluator
import kotlin.script.experimental.api.ResultValue
import kotlin.script.experimental.api.ResultWithDiagnostics
import kotlin.script.experimental.api.ScriptCompilationConfiguration
import kotlin.script.experimental.api.ScriptDiagnostic
import kotlin.script.experimental.api.ScriptEvaluationConfiguration
import kotlin.script.experimental.api.SourceCode
import kotlin.script.experimental.api.compilerOptions
import kotlin.script.experimental.api.defaultImports
import kotlin.script.experimental.api.repl
import kotlin.script.experimental.host.ScriptingHostConfiguration
import kotlin.script.experimental.jvm.baseClassLoader
import kotlin.script.experimental.jvm.defaultJvmScriptingHostConfiguration
import kotlin.script.experimental.jvm.jvm
import kotlin.script.experimental.jvm.loadDependencies
import kotlin.script.experimental.jvm.updateClasspath

class KotlinScriptEvaluator(val config: ReplConfig, val responseSender: (ReplResponse) -> Unit) {
    companion object {
        private val excludedPluginArtifacts = setOf("kotlin-scripting-compiler", "kotlin-scripting-compiler-impl", "kotlin-compiler")

        // Kotlin's report that its compiler wants JDK 17, which the REPL runs without (design/research/kotlin-version-compat.md, "JDK").
        private const val JDK_17_REPORT_MARKER = "kotlin-compiler-jdk-17-migration"

        private val reportedSeverities = setOf(ScriptDiagnostic.Severity.WARNING, ScriptDiagnostic.Severity.ERROR, ScriptDiagnostic.Severity.FATAL)

        // Frames shown for each exception when the compiler crashes on a snippet; the worker's log has the whole trace.
        private const val COMPILER_CRASH_FRAMES = 10

        // Frames shown for a trace that reaches neither the snippet nor the renderer, such as a stack overflow's, which the JVM cuts off at 1,024 frames.
        private const val UNANCHORED_TRACE_FRAMES = 30
    }

    val executionClassLoader = SnippetClassLoader(config.classpath.map { File(it).toURI().toURL() })

    private val resultRenderer = ResultRenderer(executionClassLoader)
    private val responder = ReplResponder(responseSender, resultRenderer)

    init {
        // Kotlin's K2 REPL has no provided properties, so snippets reach the responder through a global they import.
        GlobalResponder.setInstance(responder)
    }

    private val compilationConfiguration = ScriptCompilationConfiguration {
        jvm {
            updateClasspath(config.classpath.map { File(it).absoluteFile })
            updateClasspath(listOf(File(Responder::class.java.protectionDomain.codeSource.location.toURI())))
        }
        // Otherwise the scripting compiler puts its own stdlib and kotlin-reflect on the classpath after the project's.
        compilerOptions.append("-no-stdlib", "-no-reflect")
        // Ahead of the project's plugins, so they see a snippet's declarations as members (design/invariants.md, "Project runtime").
        compilerOptions.append(listOfNotNull(config.valueClassFixPlugin?.let { "-Xplugin=${File(it).absolutePath}" }))
        compilerOptions.append(
            config.pluginsClasspath.distinct()
                .map { File(it).absoluteFile }
                .filterNot {
                    val artifactName = it.nameWithoutExtension.substringBeforeLast('-')
                    artifactName in excludedPluginArtifacts || artifactName.removeSuffix("-embeddable") in excludedPluginArtifacts
                }
                .map { "-Xplugin=${it.absolutePath}" })
        compilerOptions.append(config.compilerPluginOptions.distinct().map { "plugin:${it.pluginId}:${it.optionName}=${it.value}" }.flatMap { listOf("-P", it) })
        compilerOptions.append(config.compilerArgs)

        // Not also an implicit receiver: before Kotlin 2.3.20 the compiler crashes on a snippet function that binds one,
        // as `runCatching { }` and other extensions on any type do.
        defaultImports("${GlobalResponder::class.java.name}.responder")
    }

    private val evaluationConfiguration = ScriptEvaluationConfiguration {
        jvm {
            baseClassLoader(executionClassLoader)
            loadDependencies(true)
        }
    }

    private val rootDisposable = Disposer.newDisposable("KotlinScriptEvaluator")
    private val messageCollector = ScriptDiagnosticsMessageCollector(MessageCollector.NONE)
    private val snippetHistory = ReplSnippetHistory()

    // The same as K2ReplCompiler's default host configuration, but with a history the evaluator can roll back.
    private val hostConfiguration = ScriptingHostConfiguration(defaultJvmScriptingHostConfiguration) {
        repl {
            firReplHistoryProvider(snippetHistory)
            isReplSnippetSource { _, _ -> true }
        }
    }

    private val compiler: ReplCompiler<CompiledSnippet> = KotlinReplApi.createCompiler(
        K2ReplCompiler.createCompilationState(
            messageCollector,
            rootDisposable,
            compilationConfiguration,
            hostConfiguration
        )
    )
    private val evaluator: ReplEvaluator<CompiledSnippet, *> = KotlinReplApi.createEvaluator()

    /**
     * What the compiler reported while setting up, such as a plugin that didn't load. Read here because compiling a snippet clears the collector.
     */
    val setupDiagnostics: List<String> = messageCollector.diagnostics
        .filter { it.severity in reportedSeverities && JDK_17_REPORT_MARKER !in it.message }
        .map { "${it.severity}: ${it.message}" }

    @OptIn(ExperimentalAtomicApi::class)
    private val lastSnippetId = AtomicInt(0)

    @OptIn(ExperimentalAtomicApi::class)
    suspend fun evaluate(code: String, cancellation: SnippetCancellation = SnippetCancellation()): EvalResult {
        val snippetId = lastSnippetId.addAndFetch(1)

        val snippet = object : SourceCode {
            override val text: String = code
            override val name: String = "_$snippetId"
            override val locationId: String? = "$name.kts"
        }

        // Kotlin's REPL adds a snippet to its history while resolving it and never removes it, so a snippet that
        // doesn't run to the end is taken back out here; otherwise its declarations stay visible, unset fields and all.
        val historySize = snippetHistory.getSnippetCount()
        var ranToEnd = false
        try {
            // Whatever a snippet makes the compiler or its own code throw, Errors included, is that snippet's failure, not the session's.
            val compileResult = try {
                compiler.compile(snippet, compilationConfiguration)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Logger.error(KotlinScriptEvaluator::class, "The compiler failed on snippet ${snippet.name}", e)
                val message = KotlinReplApi.unsupportedKotlinMessage(e, config.kotlinVersion, config.valueClassFixPlugin != null) ?: "The compiler failed on this snippet: ${compilerCrashTrace(e)}"
                return EvalResult.CompilationError(message, null)
            }
            return when (compileResult) {
                is ResultWithDiagnostics.Success -> {
                    val compiledSnippet = compileResult.value
                    // Evaluated even when cancelled while compiling: the compiler has chained it, and the evaluator would run it in front of the next snippet.
                    cancellation.evaluationStarting()
                    val evalResult = try {
                        evaluator.eval(compiledSnippet, evaluationConfiguration)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        return EvalResult.RuntimeError(e.message ?: e.toString(), cleanStackTrace(e))
                    }
                    when (evalResult) {
                        is ResultWithDiagnostics.Success -> {
                            val evaluatedSnippet = evalResult.value.get()
                            when (val resultValue = evaluatedSnippet.result) {
                                is ResultValue.Value -> {
                                    ranToEnd = true
                                    renderValue(resultValue.value)
                                }

                                is ResultValue.Unit -> {
                                    ranToEnd = true
                                    renderValue(Unit)
                                }

                                is ResultValue.Error -> {
                                    val originalCause = resultValue.error
                                    val cleanedStackTrace = cleanStackTrace(originalCause)
                                    EvalResult.RuntimeError(originalCause.message ?: originalCause.toString(), cleanedStackTrace)
                                }

                                is ResultValue.NotEvaluated -> {
                                    EvalResult.InternalError("Not evaluated", null)
                                }
                            }
                        }

                        is ResultWithDiagnostics.Failure -> {
                            val message = evalResult.reports.joinToString("\n") {
                                it.message + (it.exception?.let { "\nCaused by: $it" } ?: "")
                            }
                            val location = evalResult.reports.firstOrNull { it.location != null }?.location?.let {
                                CompilerMessageLocation.create(snippet.name, it.start.line, it.start.col, null)
                            }
                            EvalResult.CompilationError("Eval error: $message", location)
                        }
                    }
                }

                is ResultWithDiagnostics.Failure -> {
                    val message = compileResult.reports.joinToString("\n") { it.message }
                    val location = compileResult.reports.firstOrNull { it.location != null }?.location?.let {
                        CompilerMessageLocation.create(snippet.name, it.start.line, it.start.col, null)
                    }
                    EvalResult.CompilationError(message, location)
                }
            }
        } finally {
            // A cancelled snippet leaves nothing behind, even one that caught the interrupt and ran to its end.
            val cancelled = cancellation.finish()
            if (!ranToEnd || cancelled) snippetHistory.truncateTo(historySize)
        }
    }

    /**
     * The result of a snippet that ran to its end. Whatever showing its value throws, such as its `toString()`, fails only
     * the result: the snippet's declarations are kept, so the error says so.
     */
    private fun renderValue(value: Any?): EvalResult = try {
        EvalResult.Success(resultRenderer.renderResult(value))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        EvalResult.RuntimeError("The snippet ran and its declarations are kept, but its value couldn't be shown: $e", cleanStackTrace(e))
    }

    /** Each exception in [throwable]'s cause chain with its top frames, which say which plugin or compiler phase crashed. */
    private fun compilerCrashTrace(throwable: Throwable): String = generateSequence(throwable) { it.cause }.joinToString("\nCaused by: ") { e ->
        val frames = e.stackTrace
        buildString {
            append(e)
            frames.take(COMPILER_CRASH_FRAMES).forEach { append("\n\tat ").append(it) }
            if (frames.size > COMPILER_CRASH_FRAMES) append("\n\t... ${frames.size - COMPILER_CRASH_FRAMES} more")
        }
    }

    private fun cleanStackTrace(throwable: Throwable): String {
        val stackTrace = throwable.stackTrace

        // In K2, script frames have names like _$ID.$$eval. A value that failed to render was called by the renderer instead.
        val lastScriptIndex = stackTrace.indexOfLast { it.methodName == "\$\$eval" }
        val rendererIndex = stackTrace.indexOfFirst { it.className == ResultRenderer::class.java.name }
        val isAnchored = lastScriptIndex != -1 || rendererIndex != -1
        val relevantFrames = when {
            lastScriptIndex != -1 -> stackTrace.take(lastScriptIndex + 1)
            rendererIndex != -1 -> stackTrace.take(rendererIndex)
            else -> stackTrace.take(UNANCHORED_TRACE_FRAMES)
        }

        val sb = StringBuilder()
        sb.append(throwable.toString()).append("\n")
        for (element in relevantFrames) {
            sb.append("\tat ").append(element).append("\n")
        }
        if (!isAnchored && stackTrace.size > relevantFrames.size) {
            sb.append("\t... ${stackTrace.size - relevantFrames.size} more\n")
        }

        // Such as the first of two ways the renderer tried to read an ImageBitmap.
        for (suppressed in throwable.suppressed) {
            sb.append("Suppressed: ").append(cleanStackTrace(suppressed)).append("\n")
        }

        val cause = throwable.cause
        if (cause != null) {
            sb.append("Caused by: ").append(cleanStackTrace(cause))
        }

        return sb.toString().trim()
    }

    fun close() {
        Disposer.dispose(rootDisposable)
    }

    sealed class EvalResult {
        data class Success(val data: ReplResponse.Data) : EvalResult()
        data class CompilationError(val message: String, val location: CompilerMessageLocation?) : EvalResult()
        data class RuntimeError(val message: String, val stackTrace: String?) : EvalResult()
        data class InternalError(val message: String, val stackTrace: String?) : EvalResult()
    }
}

/**
 * The snippets later snippets resolve against, in compile order. A snippet in it that didn't run to the end breaks the
 * session: its declarations stay visible with unset state behind them, and the first snippet is the one that generates the
 * `ReplState` object every snippet keeps its state in.
 */
private class ReplSnippetHistory : FirReplHistoryProvider() {
    private val snippets = LinkedHashSet<FirReplSnippetSymbol>()

    override fun getSnippets(): Iterable<FirReplSnippetSymbol> = snippets

    override fun putSnippet(symbol: FirReplSnippetSymbol) {
        snippets.add(symbol)
    }

    override fun isFirstSnippet(symbol: FirReplSnippetSymbol): Boolean = snippets.firstOrNull() == symbol

    override fun getSnippetCount(): Int = snippets.size

    override fun removeSnippets(symbols: Collection<FirReplSnippetSymbol>) {
        snippets.removeAll(symbols)
    }

    /** Removes every snippet added after the history held [count]. */
    fun truncateTo(count: Int) {
        snippets.removeAll(snippets.drop(count))
    }
}

/**
 * Loads snippets and the project's classpath. Only the REPL's API package comes from the worker; anything else of the worker's
 * (its stdlib, coroutines, serialization, reflect) would let snippets compile against what the project lacks and fail at run time.
 * Its parent is the JDK's platform loader (the extension loader on Java 8): the bootstrap loader alone lacks `java.sql` and the other platform modules.
 */
class SnippetClassLoader(classpath: List<URL>) : URLClassLoader(classpath.toTypedArray(), ClassLoader.getSystemClassLoader().parent) {
    private val apiClassLoader = Responder::class.java.classLoader
    private val apiPackagePrefix = Responder::class.java.name.substringBeforeLast('.') + "."

    override fun loadClass(name: String, resolve: Boolean): Class<*> =
        if (name.startsWith(apiPackagePrefix)) apiClassLoader.loadClass(name) else super.loadClass(name, resolve)
}
