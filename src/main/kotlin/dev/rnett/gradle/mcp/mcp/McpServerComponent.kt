package dev.rnett.gradle.mcp.mcp

import dev.rnett.gradle.mcp.ProgressReporter
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.shared.currentRequestHandlerExtra
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.Tool
import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.serializer
import kotlin.time.Duration

data class ToolCallResult<O>(val content: O?, val isError: Boolean = false)
abstract class McpServerComponent(val name: String, val description: String) {
    /**
     * [callBound] picks each call's [CallBound] from the name its client gave, null when it gave none. [resultNote]
     * gives text to end every call's result with, error results included, from the call's session and raw arguments.
     */
    open fun register(
        server: Server,
        json: Json,
        callBound: (clientName: String?) -> Duration? = { null },
        resultNote: (sessionId: String, arguments: JsonObject?) -> String? = { _, _ -> null },
    ) {
        registrations.forEach { it(server, json, callBound, resultNote) }
    }

    open suspend fun close() {}

    @PublishedApi
    internal val registrations =
        mutableListOf<(Server, Json, (String?) -> Duration?, (String, JsonObject?) -> String?) -> Unit>()

    // Avoid structured output when possible; plain strings are easier for clients to consume.
    inline fun <reified I, reified O> tool(
        name: String,
        description: String,
        title: String? = null,
        toolAnnotations: ToolAnnotations? = null,
        noinline handler: suspend (input: I, progressReporter: ProgressReporter) -> ToolCallResult<O>
    ) {
        registrations += { server, json, callBound, resultNote ->
            val inputSerializer = json.serializersModule.serializer<I>()
            val outputSerializer = outputSerializer<O>(json)
            val outputConverter = outputConverter<O>(json, outputSerializer)

            val inputSchema = JsonSchemaFactory.generateSchema(inputSerializer, json.serializersModule)
            val outputSchema = outputSerializer?.let {
                JsonSchemaFactory.generateSchema(it, json.serializersModule).toOutput()
            }
            val tool = Tool(
                name = name,
                description = description,
                title = title,
                annotations = toolAnnotations,
                inputSchema = inputSchema.toInput(),
                outputSchema = outputSchema
            )

            server.addTool(tool) { request ->
                // Argument values can hold environment maps, properties and command lines, so only their names are logged.
                val argumentNames = request.arguments?.keys.orEmpty()
                MCP_TOOL_LOGGER.info("Executing tool call {} (arguments={})", tool.name, argumentNames)
                val extra = currentRequestHandlerExtra()
                val progress = ProgressNotificationPipeline(this, request.meta?.progressToken, extra)
                val result = try {
                    val input = json.decodeFromJsonElement(
                        inputSerializer,
                        request.arguments ?: JsonObject(emptyMap())
                    )
                    // Not the session's clientVersion, which only the initialize handshake fills: a 2026-07-28 client
                    // gives its name on each request instead.
                    val bound = callBound(extra?.clientInfo?.name)
                    val result = if (bound == null) {
                        handler(input, progress.progressReporter)
                    } else {
                        withContext(CallBound(bound)) { handler(input, progress.progressReporter) }
                    }
                    outputConverter(result)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MCP_TOOL_LOGGER.error("Error while executing tool call {} (arguments={})", tool.name, argumentNames, e)
                    CallToolResult(
                        listOf(TextContent("Error executing tool ${tool.name}: ${e.message ?: "Unknown error"}")),
                        isError = true
                    )
                } finally {
                    progress.close()
                    MCP_TOOL_LOGGER.info("Finished tool call {} (arguments={})", tool.name, argumentNames)
                }
                val note = resultNote(sessionId, request.arguments)
                if (note == null) result else result.copy(content = result.content + TextContent(note))
            }
        }
    }

    @PublishedApi
    internal inline fun <reified O> outputSerializer(json: Json): KSerializer<O>? =
        if (O::class == String::class || O::class == Unit::class || O::class == CallToolResult::class) {
            null
        } else {
            json.serializersModule.serializer<O>()
        }

    @PublishedApi
    internal inline fun <reified O> outputConverter(
        json: Json,
        outputSerializer: KSerializer<O>?
    ): (ToolCallResult<O>) -> CallToolResult = when (O::class) {
        String::class -> { result ->
            val content = result.content as String?
            CallToolResult(content?.let { listOf(TextContent(it)) } ?: emptyList(), isError = result.isError)
        }

        Unit::class -> { result ->
            CallToolResult(emptyList(), isError = result.isError)
        }

        CallToolResult::class -> { result ->
            val direct = result.content as CallToolResult?
            direct?.copy(isError = direct.isError == true || result.isError)
                ?: CallToolResult(emptyList(), isError = result.isError)
        }

        else -> {
            val serializer = requireNotNull(outputSerializer);
            { result: ToolCallResult<O> ->
                val content = result.content
                if (content == null) {
                    CallToolResult(emptyList(), isError = result.isError)
                } else {
                    val structured = json.encodeToJsonElement(serializer, content)
                    CallToolResult(
                        listOf(TextContent(json.encodeToString(structured))),
                        structuredContent = structured as? JsonObject,
                        isError = result.isError
                    )
                }
            }
        }
    }
}
