package dev.rnett.gradle.mcp.repl

import kotlinx.serialization.Serializable

@Serializable
data class KotlinCompilerPluginOption(
    val pluginId: String,
    val optionName: String,
    val value: String
)

@Serializable
data class ReplConfig(
    val classpath: List<String> = emptyList(),
    val pluginsClasspath: List<String> = emptyList(),
    val compilerPluginOptions: List<KotlinCompilerPluginOption> = emptyList(),
    val compilerArgs: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    /** The Kotlin version of the session's compiler, which the project's Gradle put on the worker's classpath. */
    val kotlinVersion: String? = null,
    /** The jar naming the worker's fix for Kotlin's value-class bug in snippets, which loads it as a compiler plugin; null when the session turned it off. */
    val valueClassFixPlugin: String? = null,
    /** How long the worker waits with no snippet in flight before it exits. Only tests shorten it; nothing an agent passes reaches it. */
    val idleLimitMillis: Long = 15 * 60 * 1000L
)

/**
 * What the server sends the worker. Neither carries an ID: the server sends a [Run] only once the previous snippet's result
 * has come back, so a [Cancel] always means the snippet in flight (design/invariants.md, "A session has one snippet in flight").
 * Encode them as [ReplRequest], so the JSON names the subclass.
 */
@Serializable
sealed class ReplRequest {
    @Serializable
    data class Run(val code: String) : ReplRequest()

    /** Interrupts the snippet in flight; with none in flight, it does nothing. */
    @Serializable
    data object Cancel : ReplRequest()
}

@Serializable
sealed class ReplResponse {

    companion object {
        const val RPC_PREFIX = "[gradle-mcp-repl-rpc]"

        /**
         * The worker's exit code when it exits after 15 idle minutes. A snippet's `exitProcess(0)` gives 0, so the idle exit can't use it.
         */
        const val IDLE_EXIT_CODE = 75
    }

    /**
     * The worker's first message once its compiler and evaluator are set up, carrying what the compiler reported while setting up.
     * A worker whose setup fails sends a [Result.InternalError] instead, then exits.
     */
    @Serializable
    data class Ready(val diagnostics: List<String> = emptyList()) : ReplResponse()

    @Serializable
    sealed class Output : ReplResponse() {
        abstract val data: String

        @Serializable
        data class Stdout(override val data: String) : Output()

        @Serializable
        data class Stderr(override val data: String) : Output()
    }

    @Serializable
    data class Logging(
        val loggerName: String,
        val level: Level,
        val message: String
    ) : ReplResponse() {
        @Serializable
        enum class Level {
            DEBUG, INFO, WARN, ERROR;
        }
    }

    @Serializable
    data class Data(
        val value: String,
        val mime: String = "text/plain",
        val meta: Map<String, String> = emptyMap()
    ) : ReplResponse()

    @Serializable
    sealed class Result : ReplResponse() {
        @Serializable
        data class Success(
            val data: Data
        ) : Result()

        @Serializable
        data class CompilationError(val message: String, val location: String?) : Result()

        @Serializable
        data class RuntimeError(val message: String, val stackTrace: String? = null) : Result()

        @Serializable
        data class InternalError(val message: String, val stackTrace: String? = null) : Result()
    }
}
