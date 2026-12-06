package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.repl.ReplResponse.Result.CompilationError
import dev.rnett.gradle.mcp.repl.ReplResponse.Result.InternalError
import dev.rnett.gradle.mcp.repl.ReplResponse.Result.RuntimeError
import dev.rnett.gradle.mcp.repl.ReplResponse.Result.Success
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.PrintStream
import java.util.*
import kotlin.system.exitProcess
import kotlin.time.Duration.Companion.minutes

class ReplWorker(val config: ReplConfig, val scanner: Scanner) {

    fun run() = runBlocking {
        // Redirect stdout/stderr to capture them during evaluation
        // and send them as JSON frames
        System.setOut(PrintStream(ReplOutputStream {
            sendResponse(ReplResponse.Output.Stdout(it))
        }, true))

        System.setErr(PrintStream(ReplOutputStream {
            sendResponse(ReplResponse.Output.Stderr(it))
        }, true))

        // `start` waits for one of these two messages, so a worker that can't set up fails `start` rather than the first snippet.
        val evaluator = try {
            KotlinScriptEvaluator(config, ::sendResponse)
        } catch (e: Throwable) {
            Logger.error(ReplWorker::class, "Setting up Kotlin's REPL failed", e)
            val message = KotlinReplApi.unsupportedKotlinMessage(e, config.kotlinVersion) ?: "The REPL worker couldn't set up Kotlin's REPL: $e"
            sendResponse(InternalError(message, e.stackTraceToString()))
            exitProcess(SETUP_FAILED_EXIT_CODE)
        }
        sendResponse(ReplResponse.Ready(evaluator.setupDiagnostics))

        var lastActivity = System.currentTimeMillis()

        val timeoutJob = launch {
            while (isActive) {
                delay(1.minutes)
                if (System.currentTimeMillis() - lastActivity > 15.minutes.inWholeMilliseconds) {
                    System.err.println("REPL worker timed out after 15 minutes of inactivity")
                    System.exit(ReplResponse.IDLE_EXIT_CODE)
                }
            }
        }

        while (isActive) {
            val line = withContext(Dispatchers.IO) {
                if (scanner.hasNextLine()) scanner.nextLine() else null
            } ?: break

            lastActivity = System.currentTimeMillis()
            if (line.isBlank()) continue

            if (!line.startsWith(ReplResponse.RPC_PREFIX)) {
                continue
            }

            Logger.info(ReplWorker::class, "Repl request received")

            try {
                val jsonLine = line.removePrefix(ReplResponse.RPC_PREFIX)
                val request = json.decodeFromString<ReplRequest>(jsonLine)
                val result = evaluator.evaluate(request.code)
                handleResult(result)
            } catch (e: Exception) {
                Logger.error(ReplWorker::class, "Repl code execution failed with exception", e)
                sendResponse(InternalError(e.message ?: e.toString(), e.stackTraceToString()))
            }
        }
        timeoutJob.cancel()
    }

    private fun handleResult(result: KotlinScriptEvaluator.EvalResult) {
        Logger.info(ReplWorker::class, "Repl request finished with result ${result::class.simpleName}")
        when (result) {
            is KotlinScriptEvaluator.EvalResult.Success -> {
                sendResponse(Success(result.data))
            }

            is KotlinScriptEvaluator.EvalResult.CompilationError -> {
                sendResponse(CompilationError(result.message, result.location?.toString()))
            }

            is KotlinScriptEvaluator.EvalResult.RuntimeError -> {
                sendResponse(RuntimeError(result.message, result.stackTrace))
            }

            is KotlinScriptEvaluator.EvalResult.InternalError -> {
                sendResponse(InternalError(result.message, result.stackTrace))
            }
        }
    }

    companion object {
        private const val SETUP_FAILED_EXIT_CODE = 2
        private val json = Json { ignoreUnknownKeys = true }
        private val stdout = System.`out`

        fun sendResponse(response: ReplResponse) {
            val line = json.encodeToString(response)
            stdout.println("${ReplResponse.RPC_PREFIX}$line")
            stdout.flush()
        }

        @JvmStatic
        fun main(args: Array<String>) {
            Scanner(System.`in`).use { scanner ->
                if (!scanner.hasNextLine()) return
                val configLine = scanner.nextLine() ?: return
                val config = json.decodeFromString<ReplConfig>(configLine)
                ReplWorker(config, scanner).run()
            }
        }
    }
}
