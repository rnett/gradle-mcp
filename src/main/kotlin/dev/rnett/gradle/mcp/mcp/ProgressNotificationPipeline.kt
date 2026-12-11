package dev.rnett.gradle.mcp.mcp

import dev.rnett.gradle.mcp.ProgressReporter
import io.modelcontextprotocol.kotlin.sdk.server.ClientConnection
import io.modelcontextprotocol.kotlin.sdk.shared.RequestHandlerExtra
import io.modelcontextprotocol.kotlin.sdk.types.ProgressNotification
import io.modelcontextprotocol.kotlin.sdk.types.ProgressNotificationParams
import io.modelcontextprotocol.kotlin.sdk.types.RequestId
import io.modelcontextprotocol.kotlin.sdk.types.ServerNotification
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory

private typealias Progress = Triple<Double, Double?, String?>

class ProgressNotificationPipeline private constructor(
    private val clientConnection: ClientConnection,
    private val progressToken: RequestId?,
    private val extra: RequestHandlerExtra?,
    private val disableSampling: Boolean,
    dispatcher: CoroutineDispatcher
) : AutoCloseable {
    constructor(
        clientConnection: ClientConnection,
        progressToken: RequestId?,
        extra: RequestHandlerExtra?,
        disableSampling: Boolean = System.getProperty("gradle.mcp.test.disableSampling") == "true"
    ) : this(clientConnection, progressToken, extra, disableSampling, Dispatchers.Default)

    private val notificationQueue = Channel<ServerNotification>(
        capacity = NOTIFICATION_REPLAY + NOTIFICATION_EXTRA_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    private val progressQueue = Channel<Progress>(
        capacity = PROGRESS_REPLAY + PROGRESS_EXTRA_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    val progressReporter: ProgressReporter by lazy {
        if (progressToken != null) {
            scope.launch {
                // null stands for "nothing reported yet", so the keep-alive wait runs from the call's start.
                val progressEvents: Flow<Progress?> = progressQueue.receiveAsFlow()
                val withKeepAlive = progressEvents.onStart { emit(null) }.transformLatest<Progress?, Progress> { event ->
                    if (event == null) {
                        keepAlive(0.0, null, KEEP_ALIVE_INITIAL_MESSAGE)
                    } else {
                        val (progress, total, message) = event
                        if (disableSampling) {
                            emit(event)
                        } else {
                            repeat(ANIMATION_STEPS) { step ->
                                if (step > 0) delay(ANIMATION_DELAY_MILLIS)
                                emit(Triple(progress, total, message?.plus(".".repeat(step))))
                            }
                        }
                        // The protocol requires progress values to increase, so a client holding to it would drop a plain repeat.
                        keepAlive(Math.nextUp(progress), total, message)
                    }
                }
                val sampled = if (disableSampling) withKeepAlive else withKeepAlive.sample(SAMPLE_PERIOD_MILLIS)
                sampled.collect { (progress, total, message) ->
                    emitProgressNotification(progress, total, message)
                }
            }
        }

        ProgressReporter { progress, total, message ->
            if (progressToken != null) {
                progressQueue.trySend(Triple(progress, total, message))
            }
        }
    }

    private suspend fun FlowCollector<Progress>.keepAlive(firstValue: Double, total: Double?, message: String?): Nothing {
        var value = firstValue
        while (true) {
            delay(KEEP_ALIVE_MILLIS)
            emit(Triple(value, total, message))
            value = Math.nextUp(value)
        }
    }

    internal fun emitProgressNotification(progress: Double, total: Double? = null, message: String? = null) {
        val token = progressToken ?: return
        emitNotification(
            ProgressNotification(
                ProgressNotificationParams(token, progress, total, message)
            )
        )
    }

    internal fun emitNotification(notification: ServerNotification) {
        notificationQueue.trySend(notification)
    }

    init {
        scope.launch {
            notificationQueue.receiveAsFlow().collect { notification ->
                try {
                    extra?.sendNotification(notification) ?: clientConnection.notification(notification)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LOGGER.error("Failed to emit MCP notification", e)
                }
            }
        }
    }

    override fun close() {
        progressQueue.cancel()
        notificationQueue.cancel()
        scope.cancel()
    }

    internal companion object {
        fun createForTest(
            clientConnection: ClientConnection,
            progressToken: RequestId?,
            extra: RequestHandlerExtra?,
            disableSampling: Boolean,
            dispatcher: CoroutineDispatcher
        ) = ProgressNotificationPipeline(clientConnection, progressToken, extra, disableSampling, dispatcher)

        const val NOTIFICATION_REPLAY = 0
        const val NOTIFICATION_EXTRA_CAPACITY = 500
        const val PROGRESS_REPLAY = 10
        const val PROGRESS_EXTRA_CAPACITY = 50
        const val ANIMATION_STEPS = 4
        const val ANIMATION_DELAY_MILLIS = 500L
        const val SAMPLE_PERIOD_MILLIS = 100L
        const val KEEP_ALIVE_MILLIS = 15_000L
        const val KEEP_ALIVE_INITIAL_MESSAGE = "Working"

        private val LOGGER = LoggerFactory.getLogger(ProgressNotificationPipeline::class.java)
    }
}
