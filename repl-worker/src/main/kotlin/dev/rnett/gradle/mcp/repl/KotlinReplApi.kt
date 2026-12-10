package dev.rnett.gradle.mcp.repl

import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.scripting.compiler.plugin.impl.K2ReplCompilationState
import org.jetbrains.kotlin.scripting.compiler.plugin.impl.K2ReplCompiler
import kotlin.script.experimental.api.CompiledSnippet
import kotlin.script.experimental.api.ReplCompiler
import kotlin.script.experimental.api.ReplEvaluator
import kotlin.script.experimental.jvm.K2ReplEvaluator

/**
 * The one place the worker reaches the parts of Kotlin's REPL API that differ between the Kotlin releases it runs against
 * (design/invariants.md, "Project runtime"). The worker is compiled against the catalog's Kotlin, and before 2.5.0
 * `K2ReplCompiler` is created through a one-argument constructor and `K2ReplEvaluator` lives in the scripting compiler, so
 * those releases get both by reflection.
 */
internal object KotlinReplApi {
    private const val PRE_2_5_EVALUATOR = "org.jetbrains.kotlin.scripting.compiler.plugin.impl.K2ReplEvaluator"

    private val isBefore2_5: Boolean = try {
        Class.forName("kotlin.script.experimental.jvm.K2ReplEvaluator", false, KotlinReplApi::class.java.classLoader)
        false
    } catch (_: ClassNotFoundException) {
        true
    }

    fun createCompiler(state: K2ReplCompilationState): ReplCompiler<CompiledSnippet> =
        if (isBefore2_5) K2ReplCompiler::class.java.getConstructor(K2ReplCompilationState::class.java).newInstance(state)
        else Current.createCompiler(state)

    @Suppress("UNCHECKED_CAST")
    fun createEvaluator(): ReplEvaluator<CompiledSnippet, *> =
        if (isBefore2_5) Class.forName(PRE_2_5_EVALUATOR).getConstructor().newInstance() as ReplEvaluator<CompiledSnippet, *>
        else Current.createEvaluator()

    /**
     * The calls as the catalog's Kotlin compiles them, kept in a class of their own so older releases never link it.
     */
    private object Current {
        fun createCompiler(state: K2ReplCompilationState): ReplCompiler<CompiledSnippet> = K2ReplCompiler(state)
        fun createEvaluator(): ReplEvaluator<CompiledSnippet, *> = K2ReplEvaluator()
    }

    /**
     * Registers [extension] from a compiler plugin. The descriptor `registerExtension` takes is a `ProjectExtensionDescriptor` up to
     * 2.3 and an `ExtensionPointDescriptor` from 2.4, so the overload is picked by what [IrGenerationExtension]'s companion is.
     */
    @OptIn(ExperimentalCompilerApi::class)
    fun registerIrGenerationExtension(storage: CompilerPluginRegistrar.ExtensionStorage, extension: IrGenerationExtension) {
        val descriptor: Any = IrGenerationExtension
        storage.javaClass.methods
            .single { it.name == "registerExtension" && it.parameterTypes.size == 2 && it.parameterTypes[0].isInstance(descriptor) }
            .invoke(storage, descriptor, extension)
    }

    /**
     * What to report for [failure], thrown while setting up Kotlin's REPL or compiling a snippet, when it's a [LinkageError] on a
     * Kotlin newer than [newestSupported]: that release's REPL changed in a way this worker doesn't know. Null otherwise.
     * When [valueClassFixLoaded], the value-class fix's compiler plugin may be what broke, so it also says how to turn it off.
     */
    fun unsupportedKotlinMessage(
        failure: Throwable,
        sessionKotlinVersion: String?,
        valueClassFixLoaded: Boolean,
        newestSupported: String = WorkerBuildConfig.KOTLIN_VERSION
    ): String? {
        if (sessionKotlinVersion == null || !isNewer(sessionKotlinVersion, newestSupported)) return null
        val linkageError = generateSequence(failure) { it.cause }.firstOrNull { it is LinkageError } ?: return null
        val valueClassFixAdvice = if (valueClassFixLoaded) {
            " Until then, `start` the session again with `valueClassFix` set to `false`: the compiler plugin behind that fix may be what this Kotlin broke."
        } else {
            ""
        }
        return "Kotlin $sessionKotlinVersion is newer than this gradle-mcp supports (up to $newestSupported), and its REPL changed in a way " +
                "this gradle-mcp can't use. Update gradle-mcp to a release that supports Kotlin $sessionKotlinVersion.$valueClassFixAdvice The error was: $linkageError"
    }

    private fun isNewer(version: String, than: String): Boolean {
        fun numbers(v: String) = v.split('.', '-').take(3).map { it.toIntOrNull() ?: 0 }
        val a = numbers(version)
        val b = numbers(than)
        val firstDifference = a.zip(b).firstOrNull { (x, y) -> x != y } ?: return false
        return firstDifference.first > firstDifference.second
    }
}
