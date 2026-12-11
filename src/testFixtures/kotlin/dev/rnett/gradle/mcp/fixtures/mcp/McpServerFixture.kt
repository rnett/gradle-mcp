package dev.rnett.gradle.mcp.fixtures.mcp

import dev.rnett.gradle.mcp.BuildConfig
import dev.rnett.gradle.mcp.DI
import dev.rnett.gradle.mcp.GradleVersionService
import dev.rnett.gradle.mcp.mcp.McpServerComponent
import dev.rnett.gradle.mcp.tools.latestStableGradleVersionInstructionsLine
import dev.rnett.gradle.mcp.mcp.closeServer
import dev.rnett.gradle.mcp.runCatchingExceptCancellation
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.ClientOptions
import io.modelcontextprotocol.kotlin.sdk.shared.RequestOptions
import io.modelcontextprotocol.kotlin.sdk.testing.ChannelTransport
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ClientCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ListToolsRequest
import io.modelcontextprotocol.kotlin.sdk.types.ListToolsResult
import io.modelcontextprotocol.kotlin.sdk.types.Method
import io.modelcontextprotocol.kotlin.sdk.types.Notification
import io.modelcontextprotocol.kotlin.sdk.types.Request
import io.modelcontextprotocol.kotlin.sdk.types.RequestResult
import kotlin.reflect.KClass
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.koin.core.module.Module
import org.koin.dsl.koinApplication
import org.slf4j.LoggerFactory

/**
 * Keeps SDK request timeouts on real time when fixture calls originate from [kotlinx.coroutines.test.runTest].
 * Caller cancellation still propagates through [withContext] to the SDK request and its peer notification.
 *
 * Every forwarding method resolves its [RequestOptions] through [resolve]: a caller-supplied
 * `options` is forwarded verbatim, and an absent `options` falls back to [FIXTURE_REQUEST_TIMEOUT]
 * so the SDK's real-time 60s default cannot fire on a healthy-but-slow fixture call.
 */
class McpFixtureClient internal constructor(
    private val delegate: Client,
    private val defaultRequestTimeout: Duration = FIXTURE_REQUEST_TIMEOUT,
) {
    suspend fun callTool(
        name: String,
        arguments: Map<String, Any?>,
        meta: Map<String, Any?> = emptyMap(),
        options: RequestOptions? = null,
    ): CallToolResult = withContext(Dispatchers.Default) {
        delegate.callTool(name, arguments, meta, resolve(options))
    }

    suspend fun callTool(request: CallToolRequest, options: RequestOptions? = null): CallToolResult =
        withContext(Dispatchers.Default) {
            delegate.callTool(request, resolve(options))
        }

    suspend fun listTools(
        request: ListToolsRequest = ListToolsRequest(),
        options: RequestOptions? = null,
    ): ListToolsResult = withContext(Dispatchers.Default) {
        delegate.listTools(request, resolve(options))
    }

    suspend fun <T : RequestResult> request(request: Request, options: RequestOptions? = null): T =
        withContext(Dispatchers.Default) {
            delegate.request(request, resolve(options))
        }

    fun <T : Notification> setNotificationHandler(method: Method, handler: (T) -> Deferred<Unit>) {
        delegate.setNotificationHandler(method, handler)
    }

    /** Caller-supplied [options] win verbatim; absent options fall back to [defaultRequestTimeout]. */
    private fun resolve(options: RequestOptions?): RequestOptions =
        options ?: RequestOptions(timeout = defaultRequestTimeout)

    companion object {
        /**
         * Fixture-owned default SDK request timeout, applied whenever a fixture call supplies no
         * [RequestOptions]. The suite's largest `runTest` deadline is 15 minutes
         * (`KmpSearchIntegrationTest`), so 30 minutes exceeds every `runTest` deadline: `runTest`
         * becomes the sole binding deadline and the SDK's real-time
         * `io.modelcontextprotocol.kotlin.sdk.shared.DEFAULT_REQUEST_TIMEOUT` (60s) cannot fire on a
         * healthy-but-slow call.
         *
         * The fixture deliberately hops calls onto [Dispatchers.Default] (real time), so `runTest`
         * timeouts do not bound the SDK request; those generous real-time `runTest` timeouts remain
         * required (design/invariants.md).
         *
         * Named `FIXTURE_REQUEST_TIMEOUT` (not `DEFAULT_REQUEST_TIMEOUT`) to avoid colliding with
         * the SDK's same-named 60s constant imported from
         * [io.modelcontextprotocol.kotlin.sdk.shared].
         */
        val FIXTURE_REQUEST_TIMEOUT: Duration = 30.minutes
    }
}

/**
 * Test fixture that connects a real SDK server and client through a [ChannelTransport] pair.
 */
class McpServerFixture(
    private val clientCapabilities: ClientCapabilities = ClientCapabilities(),
    private val koinModules: List<Module> = emptyList(),
    /**
     * Component classes whose lifecycle is owned outside this fixture (e.g. a class-scoped
     * [dev.rnett.gradle.mcp.gradle.GradleProvider] shared across test methods). [close] skips
     * these components when closing the server, so the owning test class closes them exactly once
     * at class teardown instead of per method. Defaults to empty = current per-method close.
     */
    private val excludeFromClose: Set<KClass<out McpServerComponent>> = emptySet(),
    /** The name the client gives as it connects, which the server's [callBound] reads. */
    clientName: String = "gradle-mcp-test-client",
    /**
     * How long a call may run before the server hands it over, by client name. None by default, so a slow
     * build on a cold machine never hands over in a test that doesn't expect it.
     */
    callBound: (clientName: String?) -> Duration? = { null },
) {
    private val logger = LoggerFactory.getLogger(McpServerFixture::class.java)

    val scope = CoroutineScope(Dispatchers.Default + SupervisorJob() + CoroutineExceptionHandler { _, throwable ->
        logger.error("Exception in fixture scope", throwable)
    })

    private val transports = ChannelTransport.createLinkedPair()

    val koinApp = koinApplication {
        allowOverride(true)
        modules(koinModules)
    }

    val koin = koinApp.koin
    val components = koin.get<List<McpServerComponent>>()
    val server = DI.createServer(
        koin.get(),
        components,
        latestGradleVersionInstructions = koin.getOrNull<GradleVersionService>()?.let { versionService ->
            runBlocking { latestStableGradleVersionInstructionsLine(versionService.resolveLatestStable()) }
        } ?: "The latest Gradle version is ${BuildConfig.GRADLE_VERSION}.",
        callBound = callBound
    )
    private val sdkClient = Client(
        Implementation(clientName, "test"),
        ClientOptions(clientCapabilities)
    )
    val client = McpFixtureClient(sdkClient)

    suspend fun start() = withContext(Dispatchers.Default) {
        server.createSession(transports.serverTransport)
        sdkClient.connect(transports.clientTransport)
    }

    suspend fun close() {
        runCatchingExceptCancellation { sdkClient.close() }
        runCatchingExceptCancellation {
            closeServer(server, components.filterNot { it::class in excludeFromClose })
        }
        runCatchingExceptCancellation { transports.clientTransport.close() }
        runCatchingExceptCancellation { transports.serverTransport.close() }
        koinApp.close()
        scope.cancel("Test cleanup")
        scope.coroutineContext[Job]?.join()
    }
}
