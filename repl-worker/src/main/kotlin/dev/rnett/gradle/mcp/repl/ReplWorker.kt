package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.repl.ReplResponse.Result.CompilationError
import dev.rnett.gradle.mcp.repl.ReplResponse.Result.InternalError
import dev.rnett.gradle.mcp.repl.ReplResponse.Result.RuntimeError
import dev.rnett.gradle.mcp.repl.ReplResponse.Result.Success
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.io.PrintStream
import java.util.*
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import kotlin.system.exitProcess

class ReplWorker(val config: ReplConfig, val scanner: Scanner) {

    private sealed class Input {
        class Snippet(val code: String, val cancellation: SnippetCancellation) : Input()
        object End : Input()
    }

    private val inputs = LinkedBlockingQueue<Input>()
    private val idleExit = IdleExit(TimeUnit.MILLISECONDS.toNanos(config.idleLimitMillis))

    /**
     * Runs snippets on this thread, one at a time, while another thread reads requests so a cancel reaches the snippet running now.
     * Each snippet is evaluated in a `runBlocking` of its own, because an interrupt ends a `runBlocking`: one around the whole loop
     * would end the worker on an interrupt meant for a snippet.
     */
    fun run() {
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
            val message = KotlinReplApi.unsupportedKotlinMessage(e, config.kotlinVersion, config.valueClassFixPlugin != null) ?: "The REPL worker couldn't set up Kotlin's REPL: $e"
            sendResponse(InternalError(message, e.stackTraceToString()))
            exitProcess(SETUP_FAILED_EXIT_CODE)
        }
        sendResponse(ReplResponse.Ready(evaluator.setupDiagnostics))

        thread(isDaemon = true, name = "repl-request-reader") { readRequests() }
        thread(isDaemon = true, name = "repl-idle-exit") { idleExit.watch() }

        while (true) {
            val input = try {
                inputs.take()
            } catch (_: InterruptedException) {
                // A cancel only interrupts a snippet while it evaluates, so this one is no snippet's.
                continue
            }
            if (input !is Input.Snippet) break

            val result = try {
                runBlocking { evaluator.evaluate(input.code, input.cancellation) }
            } catch (e: Exception) {
                Logger.error(ReplWorker::class, "Repl code execution failed with exception", e)
                KotlinScriptEvaluator.EvalResult.InternalError(e.message ?: e.toString(), e.stackTraceToString())
            } finally {
                // Before the result goes out, since the server may send the next snippet as soon as it has it.
                idleExit.snippetFinished()
            }
            handleResult(result)
        }
    }

    private fun readRequests() {
        // The protocol's order makes a cancel always the latest snippet's: the next snippet comes only after this one's result.
        var current: SnippetCancellation? = null
        while (scanner.hasNextLine()) {
            val line = scanner.nextLine()
            if (!line.startsWith(ReplResponse.RPC_PREFIX)) continue

            val request = try {
                json.decodeFromString<ReplRequest>(line.removePrefix(ReplResponse.RPC_PREFIX))
            } catch (e: Exception) {
                // No result is sent for it: one sent while a snippet runs would be taken for that snippet's. The exception's
                // message quotes the line, which holds a snippet's code, so only its type is logged.
                Logger.error(ReplWorker::class, "Couldn't read a REPL request of ${line.length} characters: ${e::class.java.name}")
                continue
            }
            when (request) {
                is ReplRequest.Run -> {
                    Logger.info(ReplWorker::class, "Repl request received")
                    val cancellation = SnippetCancellation()
                    current = cancellation
                    idleExit.snippetArrived()
                    inputs.put(Input.Snippet(request.code, cancellation))
                }

                ReplRequest.Cancel -> {
                    Logger.info(ReplWorker::class, "Repl cancel received")
                    current?.cancel()
                }
            }
        }
        inputs.put(Input.End)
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

    /** Exits the worker once it has gone its limit with no snippet in flight, counted from when the last one finished, and never while one is. */
    private class IdleExit(private val limitNanos: Long) {
        private val lock = ReentrantLock()
        private val finished = lock.newCondition()
        private var isSnippetInFlight = false
        private var lastFinished = System.nanoTime()

        fun snippetArrived() = lock.withLock { isSnippetInFlight = true }

        fun snippetFinished() = lock.withLock {
            isSnippetInFlight = false
            lastFinished = System.nanoTime()
            finished.signalAll()
        }

        fun watch() {
            lock.withLock {
                while (true) {
                    if (isSnippetInFlight) {
                        finished.await()
                        continue
                    }
                    val remaining = lastFinished + limitNanos - System.nanoTime()
                    if (remaining <= 0) {
                        // Exits holding the lock, so no snippet can start in the meantime.
                        System.err.println("REPL worker timed out after 15 minutes of inactivity")
                        exitProcess(ReplResponse.IDLE_EXIT_CODE)
                    }
                    finished.awaitNanos(remaining)
                }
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
