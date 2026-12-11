package dev.rnett.gradle.mcp.mcp

import kotlinx.coroutines.currentCoroutineContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * How long a tool call may run before the client named [clientName] would end it, with a margin, or null where the client never does.
 * [sharedServer] is true when the server runs over Streamable HTTP rather than stdio.
 * The names and limits are in `design/research/mcp-clients.md`.
 */
fun clientCallBound(clientName: String?, sharedServer: Boolean): Duration? = when {
    clientName == "codex-mcp-client" -> 270.seconds
    clientName == "antigravity-client" -> 150.seconds
    clientName != null && clientName.startsWith("local-agent-mode-") -> 50.seconds
    // Claude Code gives an HTTP server a minute to send response headers, which this server sends only with the result.
    clientName == "claude-code" -> if (sharedServer) 50.seconds else null
    clientName == "opencode" || clientName == "pi" -> null
    else -> 150.seconds
}

/** The current tool call's [clientCallBound], put in the handler's context by the tool adapter when there is one. */
class CallBound(val duration: Duration) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<CallBound>
}

suspend fun currentCallBound(): Duration? = currentCoroutineContext()[CallBound]?.duration
