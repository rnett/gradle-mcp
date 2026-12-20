package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.BuildConfig
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.gradle.BundledJarProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.future.asDeferred
import kotlinx.coroutines.future.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import java.io.File
import java.io.IOException
import java.util.Scanner
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.io.path.absolutePathString
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource

sealed class ReplSession {
    data class Running(val process: Process) : ReplSession()
    data class Terminated(val exitCode: Int, val output: String) : ReplSession()
}

/** A worker that has set up Kotlin's REPL, with what the compiler reported while setting up. */
data class StartedReplSession(val process: Process, val setupDiagnostics: List<String>)

/** A worker that couldn't set up Kotlin's REPL, with the worker's message. */
class ReplStartException(message: String) : Exception(message)

/** A snippet that couldn't run because another snippet of its session was still running after it waited, with a message saying so. */
class ReplSessionBusyException(message: String) : Exception(message)

/** A snippet stopped because it was still running when its call had to return, with a message saying so, and saying when its session ended. */
class ReplSnippetStoppedException(message: String) : Exception(message)

interface ReplManager : AutoCloseable {
    /**
     * Starts a worker for [sessionId], replacing any it had, and waits until it has set up Kotlin's REPL.
     * The worker runs on its own jars and [workerClasspath], its libraries and the session's Kotlin compiler.
     * Throws [ReplStartException] when it can't, including when another start or a stop on [sessionId] comes before it's ready.
     * A start that throws or is cancelled ends its worker, and forgets [sessionId] unless a later start's session has replaced its own.
     * A snippet still running in the replaced worker returns saying the session was restarted.
     */
    suspend fun startSession(sessionId: String, config: ReplConfig, javaExecutable: String, workerClasspath: List<String>): StartedReplSession

    /**
     * The session's state, or null if [sessionId] was never started or was terminated.
     * A session whose worker exited stays known as [ReplSession.Terminated] until it is started again or terminated.
     */
    fun getSession(sessionId: String): ReplSession?

    /** Ends the session's worker and forgets the session. A snippet still running in it returns saying the session was stopped. */
    suspend fun terminateSession(sessionId: String)
    suspend fun closeAll()

    /**
     * Runs [code] in the session and returns what the worker sends for it, ending with its result, reporting progress while it runs.
     * A session runs one snippet at a time: this waits up to ten seconds for a snippet already running, then throws
     * [ReplSessionBusyException]. A collection that ends before the result, such as a cancelled call's, first stops the snippet,
     * ending the worker if it won't stop. With a [stopAfter], counted from the start of the collection, a snippet still running then is
     * stopped the same way, and the flow throws [ReplSnippetStoppedException] after what the snippet sent before.
     */
    context(progress: ProgressReporter)
    fun runSnippet(sessionId: String, code: String, stopAfter: Duration?): Flow<ReplResponse>

    override fun close() {
        kotlinx.coroutines.runBlocking {
            closeAll()
        }
    }
}

/**
 * Manager for REPL sessions.
 * Implements Step 4 of the REPL implementation plan.
 */
class DefaultReplManager(
    private val bundledJarProvider: BundledJarProvider
) : ReplManager {
    private val sessions = ConcurrentHashMap<String, ReplSessionState>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val closed = AtomicBoolean(false)

    private class ReplSessionState(val process: Process, val config: ReplConfig) {
        val logJobs: MutableList<Job> = mutableListOf()

        @Volatile
        var lastActivity: Instant = Instant.fromEpochMilliseconds(System.currentTimeMillis())
        val outputBuffer: java.util.Queue<String> = java.util.concurrent.ConcurrentLinkedQueue()
        // A `run` that reads more slowly than the worker prints holds back the reader, and through the pipe the snippet, rather than
        // losing lines; with no `run` reading, nothing waits and only the newest frames are kept.
        private val _responses: MutableSharedFlow<ReplResponse> = MutableSharedFlow(200, extraBufferCapacity = 50, onBufferOverflow = BufferOverflow.SUSPEND)
        val responses = _responses.asSharedFlow()

        /**
         * Held by a `run` from before it sends its snippet until the snippet's result has come back or the worker has ended, so
         * every result the worker sends belongs to the run holding it (design/invariants.md, "A session has one snippet in flight").
         */
        val turn = Mutex()

        /** When the run holding [turn] took it. */
        @Volatile
        var turnTakenAt: TimeMark = TimeSource.Monotonic.markNow()

        private val endReason = AtomicReference<ReplResponse.Result.InternalError?>(null)

        /** Why the worker ended, or the internal error it reported, which every later `run` gets. */
        val terminalError: ReplResponse.Result.InternalError? get() = endReason.load()

        suspend fun emitResponse(response: ReplResponse) {
            if (response is ReplResponse.Result.InternalError) {
                end(response)
            } else {
                _responses.emit(response)
            }
        }

        /** Records why the worker ended, unless a reason came first, and hands it to the snippet in flight as its result. */
        suspend fun end(reason: ReplResponse.Result.InternalError) {
            if (endReason.compareAndSet(null, reason)) {
                _responses.emit(reason)
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        fun clearResponsesBuffer() {
            _responses.resetReplayCache()
        }

        fun addOutput(line: String) {
            outputBuffer.add(line)
            while (outputBuffer.size > 100) {
                outputBuffer.poll()
            }
        }

        fun getRecentOutput(limit: Int = 10): String {
            return outputBuffer.toList().takeLast(limit).joinToString("\n")
        }
    }

    override suspend fun startSession(sessionId: String, config: ReplConfig, javaExecutable: String, workerClasspath: List<String>): StartedReplSession {
        val session = startProcess(sessionId, config, javaExecutable, workerClasspath)
        try {
            // Swapped in, never removed and then added, so a session another start put under the ID in between is ended, not orphaned.
            sessions.put(sessionId, session)?.let { endWorker(sessionId, it, restartedWhileRunning) }
            val writer = session.process.outputStream.bufferedWriter()
            writer.write(Json.encodeToString(config))
            writer.newLine()
            writer.flush()
            // The worker sends Ready once set up, or an InternalError when setup fails; the watchdog sends one if it exits first,
            // and a later start or a stop that ends the worker sends its reason.
            val first = session.responses.first { it is ReplResponse.Ready || it is ReplResponse.Result.InternalError }
            if (first is ReplResponse.Ready) {
                return StartedReplSession(session.process, first.diagnostics)
            }
            val error = first as ReplResponse.Result.InternalError
            throw ReplStartException(listOfNotNull(error.message, error.stackTrace).joinToString("\n"))
        } catch (e: Throwable) {
            // A start that fails or is cancelled ends its own worker. It forgets the session only while it's still the one under the
            // ID: a later start may have put its own there, which stays.
            sessions.remove(sessionId, session)
            endWorker(sessionId, session, startDidNotFinish)
            throw e
        }
    }

    override fun getSession(sessionId: String): ReplSession? {
        val session = sessions[sessionId] ?: return null
        if (!session.process.isAlive) {
            return ReplSession.Terminated(session.process.exitValue(), session.outputBuffer.joinToString("\n"))
        }
        // Keep lastActivity update for potential future use, but manager no longer enforces timeouts
        session.lastActivity = Instant.fromEpochMilliseconds(System.currentTimeMillis())
        return ReplSession.Running(session.process)
    }

    /** Starts a worker and reads its output, without registering it or sending it its config. */
    private fun startProcess(sessionId: String, config: ReplConfig, javaExecutable: String, workerClasspath: List<String>): ReplSessionState {
        LOGGER.info(
            "Starting REPL worker for session {} (javaExecutable={}, kotlinVersion={}, classpath={}, pluginsClasspath={}, compilerPluginOptions={}, compilerArgs={}, env={})",
            sessionId, javaExecutable, config.kotlinVersion, config.classpath, config.pluginsClasspath, config.compilerPluginOptions, config.compilerArgs, config.env.keys
        )
        // The API jar stays separate from the worker's, since snippets compile against it without the worker's libraries.
        val classpath = (listOf(BuildConfig.REPL_WORKER_JAR, BuildConfig.REPL_API_JAR).map { bundledJarProvider.extractJar(it).absolutePathString() } + workerClasspath)
            .joinToString(File.pathSeparator)

        val process = ProcessBuilder(
            javaExecutable,
            "-cp",
            classpath,
            WORKER_MAIN_CLASS
        ).apply {
            // config.env is the whole environment, already built from the session's envSource, so nothing of the server's is kept.
            environment().clear()
            environment().putAll(config.env)
        }.start()

        LOGGER.info("Process started: {}", process.pid())

        val session = ReplSessionState(process, config)

        val stdoutReader = scope.launch(Dispatchers.IO) {
            try {
                val scanner = Scanner(process.inputStream)
                while (scanner.hasNextLine()) {
                    val line = scanner.nextLine() ?: break
                    if (line.startsWith(ReplResponse.RPC_PREFIX)) {
                        val jsonLine = line.removePrefix(ReplResponse.RPC_PREFIX)
                        try {
                            val response = RPC_JSON.decodeFromString<ReplResponse>(jsonLine)
                            session.emitResponse(response)
                            if (response is ReplResponse.Logging) {
                                logMessage(process, sessionId, response)
                            }
                        } catch (e: Exception) {
                            // The line can carry a snippet's output or value, so neither it nor the recent output holds it.
                            LOGGER.error("Failed to decode REPL RPC message of {} characters (sessionId={})", line.length, sessionId, e)
                        }
                    } else {
                        session.addOutput("STDOUT: $line")
                        logStdout(sessionId, line)
                    }
                }
            } catch (e: Exception) {
                LOGGER.error("Error reading REPL worker output (sessionId={})", sessionId, e)
            }
        }
        session.logJobs.add(stdoutReader)

        // Independent watchdog coroutine to catch crashes immediately, even if streams are hung by zombie subprocesses
        session.logJobs.add(
            scope.launch(Dispatchers.IO) {
                process.onExit().asDeferred().await()
                // Let the worker's last messages, such as why its setup failed, arrive before reporting the exit.
                // A child process holding the pipe open keeps the reader going, so the wait is bounded.
                withTimeoutOrNull(5.seconds) { stdoutReader.join() }
                if (isActive) {
                    session.end(ReplResponse.Result.InternalError(exitMessage(process.exitValue(), session.getRecentOutput())))
                }
            }
        )

        session.logJobs.add(
            scope.launch(Dispatchers.IO) {
                val scanner = Scanner(process.errorStream)
                while (scanner.hasNextLine()) {
                    val line = scanner.nextLine() ?: break
                    session.addOutput("STDERR: $line")
                    MDC.put("sessionId", sessionId)
                    try {
                        // Raw worker output can carry anything a snippet's child process prints, so only its size is logged.
                        LOGGER.warn("REPL worker stderr line of {} characters", line.length)
                    } finally {
                        MDC.remove("sessionId")
                    }
                }
            }
        )

        return session
    }

    private fun logMessage(process: Process, sessionId: String, message: ReplResponse.Logging) {
        LoggerFactory.getLogger(message.loggerName)
            .atLevel(message.level.toSlf4j())
            .addKeyValue("replSessionId", sessionId)
            .addKeyValue("replProcessId", process.pid())
            .log(message.message)
    }

    private fun ReplResponse.Logging.Level.toSlf4j(): org.slf4j.event.Level {
        return when (this) {
            ReplResponse.Logging.Level.DEBUG -> org.slf4j.event.Level.DEBUG
            ReplResponse.Logging.Level.INFO -> org.slf4j.event.Level.INFO
            ReplResponse.Logging.Level.WARN -> org.slf4j.event.Level.WARN
            ReplResponse.Logging.Level.ERROR -> org.slf4j.event.Level.ERROR
        }
    }

    override suspend fun terminateSession(sessionId: String) {
        sessions.remove(sessionId)?.let { endWorker(sessionId, it, stoppedWhileRunning) }
    }

    /**
     * Ends [session]'s worker and its child processes, even when the caller is cancelled: a caller that took the session out of
     * [sessions] is the only one left to end it. [reason] is recorded first, so a snippet still running gets it as its result rather
     * than the watchdog's "terminated unexpectedly".
     */
    private suspend fun endWorker(sessionId: String, session: ReplSessionState, reason: ReplResponse.Result.InternalError) = withContext(NonCancellable) {
        session.end(reason)
        LOGGER.info("Terminating REPL worker for session $sessionId")
        withContext(Dispatchers.IO) {
            // Listed before the worker is killed: on Linux and macOS its children are handed to another parent once it exits,
            // and are no longer its descendants.
            val descendants = runCatching { session.process.toHandle().descendants().toList() }.getOrDefault(emptyList())
            session.process.destroyForcibly()
            descendants.forEach { it.destroyForcibly() }
            // Ensure the process has actually exited before returning
            session.process.waitFor()
        }
        LOGGER.info("REPL worker for session $sessionId terminated with exit code ${session.process.exitValue()}")
        cleanupSession(session)
    }

    private fun cleanupSession(session: ReplSessionState) {
        // Close all process streams to unblock any readers/writers
        runCatching { session.process.outputStream.close() }
        runCatching { session.process.inputStream.close() }
        runCatching { session.process.errorStream.close() }

        // Cancel log collection coroutines and wait briefly for them to finish to avoid hangs on blocked reads
        session.logJobs.forEach { job ->
            job.cancel()
        }
    }

    private fun exitMessage(exitCode: Int, recentOutput: String): String {
        if (exitCode == ReplResponse.IDLE_EXIT_CODE) {
            return "The REPL session ended after 15 idle minutes. Call `start` with its `sessionId` to bring it back with fresh state."
        }
        return buildString {
            append("The REPL worker process terminated unexpectedly with exit code $exitCode.")
            if (recentOutput.isNotEmpty()) {
                append("\n\nRecent output (last 10 lines):\n$recentOutput")
            }
        }
    }

    private fun logStdout(sessionId: String, line: String) {
        MDC.put("sessionId", sessionId)
        try {
            LOGGER.info("REPL worker stdout line of {} characters", line.length)
        } finally {
            MDC.remove("sessionId")
        }
    }

    context(progress: ProgressReporter)
    override fun runSnippet(sessionId: String, code: String, stopAfter: Duration?): Flow<ReplResponse> = flow {
        // Counted from before the wait for the turn, so that wait never eats the margin the stop needs before the client's limit.
        val started = TimeSource.Monotonic.markNow()
        val session = sessions[sessionId] ?: error("No active REPL session with ID $sessionId")

        // Twice the cancel's wait, so a run sent right after a cancel always sees how the cancelled snippet's stop ended.
        withTimeoutOrNull(TURN_WAIT) { session.turn.lock() }
            ?: throw ReplSessionBusyException(busyMessage(sessionId, session.turnTakenAt.elapsedNow()))
        // True from when the snippet is written until its result has come back or it has been stopped.
        var inFlight = false
        try {
            session.turnTakenAt = TimeSource.Monotonic.markNow()

            session.terminalError?.let {
                emit(it)
                return@flow
            }
            if (!session.process.isAlive) {
                session.end(ReplResponse.Result.InternalError(exitMessage(session.process.exitValue(), session.getRecentOutput())))
                emit(session.terminalError!!)
                return@flow
            }

            session.clearResponsesBuffer()

            // Check again after clearing buffer to catch races with the log monitoring coroutines
            session.terminalError?.let {
                emit(it)
                return@flow
            }

            try {
                send(session, ReplRequest.Run(code)) { inFlight = true }
            } catch (e: IOException) {
                session.end(sendFailure(session, e))
                emit(session.terminalError!!)
                return@flow
            }
            LOGGER.info("Request written to session $sessionId")

            val untilResult = session.responses.transformWhile {
                emit(it)
                it !is ReplResponse.Result
            }
            val finished = coroutineScope {
                val progressTicks = launch { reportRunning() }
                val gotResult = if (stopAfter == null) {
                    emitAll(untilResult)
                    true
                } else {
                    withTimeoutOrNull(stopAfter - started.elapsedNow()) { emitAll(untilResult) } != null
                }
                progressTicks.cancel()
                gotResult
            }
            inFlight = false
            if (!finished) {
                withContext(NonCancellable) { stopSnippet(sessionId, session, endedAfterBound) }
                throw ReplSnippetStoppedException(session.terminalError?.message ?: stoppedAtBound)
            }
        } catch (e: Throwable) {
            // Whatever ends this run before its result, the snippet stops before the turn is freed, so the next one never reads its output.
            if (inFlight) {
                withContext(NonCancellable) { stopSnippet(sessionId, session, endedAfterCancel) }
            }
            throw e
        } finally {
            session.turn.unlock()
        }
    }

    /** Writes [request] to the worker, calling [onWritten] once it's written, even when the caller is cancelled meanwhile. */
    private suspend fun send(session: ReplSessionState, request: ReplRequest, onWritten: () -> Unit = {}) = withContext(Dispatchers.IO) {
        val line = ReplResponse.RPC_PREFIX + Json.encodeToString(ReplRequest.serializer(), request) + '\n'
        session.process.outputStream.write(line.encodeToByteArray())
        session.process.outputStream.flush()
        onWritten()
    }

    context(progress: ProgressReporter)
    private suspend fun reportRunning() {
        val started = TimeSource.Monotonic.markNow()
        while (true) {
            delay(PROGRESS_INTERVAL)
            val seconds = started.elapsedNow().inWholeSeconds
            progress.report(seconds.toDouble(), null, "Running snippet (${seconds}s)")
        }
    }

    /**
     * Stops the snippet of a run that ended before its result: tells the worker to interrupt it and waits for its result, which is
     * thrown away, or for the worker to exit. A snippet still running after [CANCEL_WAIT] ends the worker with [endReason]; the session
     * keeps its ID, and its next run says why.
     */
    private suspend fun stopSnippet(sessionId: String, session: ReplSessionState, endReason: ReplResponse.Result.InternalError) {
        try {
            send(session, ReplRequest.Cancel)
        } catch (_: IOException) {
            // The worker is already gone, which the wait below sees.
        }
        val stopped = withTimeoutOrNull(CANCEL_WAIT) {
            merge<Any>(session.responses.filter { it is ReplResponse.Result }, flow { emit(session.process.onExit().await()) }).first()
        }
        if (stopped == null) {
            LOGGER.info("A stopped snippet in session {} didn't stop within {}, so its worker is ended", sessionId, CANCEL_WAIT)
            endWorker(sessionId, session, endReason)
        }
    }

    private fun sendFailure(session: ReplSessionState, e: IOException): ReplResponse.Result.InternalError {
        LOGGER.warn("IOException while sending request: ${e.message}")
        val exitCode = if (!session.process.isAlive) {
            session.process.exitValue()
        } else {
            null
        }

        val recentOutput = session.getRecentOutput()
        val errorMessage = if (exitCode == ReplResponse.IDLE_EXIT_CODE) {
            exitMessage(exitCode, recentOutput)
        } else if (exitCode != null) {
            buildString {
                append("The REPL worker process terminated unexpectedly with exit code $exitCode. ")
                append("This usually indicates a fatal error during initialization or code execution. ")
                if (recentOutput.isNotEmpty()) {
                    append("\n\nRecent output (last 10 lines):\n$recentOutput")
                } else {
                    append("Check the logs for details.")
                }
            }
        } else {
            "Failed to send request to REPL worker: ${e.message}"
        }
        return ReplResponse.Result.InternalError(errorMessage, e.stackTraceToString())
    }

    private fun busyMessage(sessionId: String, running: Duration) =
        "REPL session $sessionId is still running a snippet, started ${running.inWholeSeconds} seconds ago; this `run` waited ${TURN_WAIT.inWholeSeconds} seconds for it. " +
                "A session runs one snippet at a time: wait for that call to return, or run this snippet in a second session. " +
                "If that snippet is stuck, `start` with this `sessionId` ends it and brings the session back with fresh state."

    /**
     * Terminates all active worker processes.
     */
    override suspend fun closeAll() {
        if (!closed.compareAndSet(false, true)) return
        sessions.keys().toList().forEach { terminateSession(it) }
        // Give the OS a brief moment to release any file handles on Windows
        delay(20)
        scope.cancel()
    }

    companion object {
        private val LOGGER = LoggerFactory.getLogger(DefaultReplManager::class.java)
        private const val WORKER_MAIN_CLASS = "dev.rnett.gradle.mcp.repl.ReplWorker"

        // A decode error is logged, and by default its message quotes the line, which can carry a snippet's output or value.
        @OptIn(ExperimentalSerializationApi::class)
        private val RPC_JSON = Json { exceptionsWithDebugInfo = false }

        /** How long a cancelled snippet has to stop before its worker is ended. */
        private val CANCEL_WAIT = 5.seconds

        /** How long a `run` waits for the snippet of its session that's running. */
        private val TURN_WAIT = CANCEL_WAIT * 2

        private val PROGRESS_INTERVAL = 15.seconds

        // A `start` that another start or a `stop` overtakes before its worker is ready fails with these too.
        private val stoppedWhileRunning = ReplResponse.Result.InternalError("The REPL session was stopped with `stop` while this call was in progress.")
        private val restartedWhileRunning = ReplResponse.Result.InternalError("The REPL session was restarted by `start` while this call was in progress, and now has fresh state.")
        private val startDidNotFinish = ReplResponse.Result.InternalError(
            "The REPL session ended because the `start` restarting it didn't finish. Call `start` without a `sessionId` to begin a new session."
        )
        private val endedAfterCancel = ReplResponse.Result.InternalError(
            "The REPL session ended because a cancelled snippet didn't stop within ${CANCEL_WAIT.inWholeSeconds} seconds; code that never waits, such as a busy loop, " +
                    "can't be interrupted. Call `start` with its `sessionId` to bring it back with fresh state."
        )

        private const val LONGER_WORK = "Work that takes longer goes on a thread the snippet starts, kept in a value a later snippet checks on."

        private val stoppedAtBound =
            "The snippet was still running after the time this client allows a call, so it was stopped; like a snippet that throws, " +
                    "it left nothing behind but what it had already done. $LONGER_WORK"
        private val endedAfterBound = ReplResponse.Result.InternalError(
            "The REPL session ended because a snippet still running after the time the client allows a call didn't stop within ${CANCEL_WAIT.inWholeSeconds} seconds; " +
                    "code that never waits, such as a busy loop, can't be interrupted. $LONGER_WORK Call `start` with its `sessionId` to bring it back with fresh state."
        )
    }
}
