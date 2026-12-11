package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.DI
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.gradle.GradleProjectRoot
import dev.rnett.gradle.mcp.gradle.build.BoundedWait
import dev.rnett.gradle.mcp.repl.ReplConfigWithJava
import dev.rnett.gradle.mcp.repl.ReplEnvironmentService
import io.mockk.mockk
import io.modelcontextprotocol.kotlin.sdk.server.ClientConnection
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import kotlin.test.assertNull
import kotlin.time.Duration

/**
 * A client's cancel reaches the server only as the handler's coroutine being cancelled, so the client never sees what a cancelled handler
 * returns; this calls the registered handler directly to see it.
 */
class ReplStartCancellationTest {

    @Test
    fun `a start cancelled while its environment resolves ends as a cancel, not an error result`() = runTest {
        val resolving = CompletableDeferred<Unit>()
        val environment = object : ReplEnvironmentService {
            context(progress: ProgressReporter)
            override suspend fun resolveReplEnvironment(
                projectRoot: GradleProjectRoot,
                projectPath: String,
                sourceSet: String,
                additionalDependencies: List<String>,
                handOffAfter: Duration?
            ): BoundedWait<ReplConfigWithJava> {
                resolving.complete(Unit)
                awaitCancellation()
            }
        }
        val replTools = ReplTools(mockk(relaxed = true), mockk(relaxed = true), environment, mockk(relaxed = true), mockk(relaxed = true))
        val handler = DI.createServer(DI.json, listOf(replTools)).tools.getValue(ToolNames.REPL).handler
        val request = CallToolRequest(
            CallToolRequestParams(
                name = ToolNames.REPL,
                arguments = buildJsonObject {
                    put("command", "start")
                    put("projectRoot", "project")
                    put("projectPath", ":")
                    put("sourceSet", "main")
                }
            )
        )

        var returned: CallToolResult? = null
        val call = launch { returned = handler(mockk<ClientConnection>(relaxed = true), request) }
        resolving.await()
        call.cancelAndJoin()

        assertNull(returned, "The cancelled start returned a result instead of ending as a cancel: $returned")
    }
}
