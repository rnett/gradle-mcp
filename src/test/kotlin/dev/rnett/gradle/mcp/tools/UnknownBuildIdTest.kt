package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import dev.rnett.gradle.mcp.gradle.GradleInvocationArguments
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import dev.rnett.gradle.mcp.gradle.build.FinishedBuild
import dev.rnett.gradle.mcp.gradle.build.TestResults
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.assertContains
import kotlin.test.assertTrue
import kotlin.time.Clock

class UnknownBuildIdTest : BaseMcpServerTest() {

    private suspend fun callForText(tool: String, args: Map<String, Any?>): String {
        val response = server.client.callTool(tool, args)!!
        val text = response.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        assertTrue(response.isError == true, "Expected an error result, got: $text")
        return text
    }

    private fun assertUnknownBuildMessage(text: String, id: String) {
        assertContains(text, "No build has the ID $id.")
        assertContains(text, "no build survives a restart of the server")
        assertContains(text, "call `${ToolNames.QUERY_BUILD}` without a `buildId`")
    }

    // An ID from a previous server run (counted), a UUID, and a well-formed random ID this server never minted.
    @ParameterizedTest
    @ValueSource(strings = ["b-3", "0f8fad5b-d9cb-469f-a165-70867728950e", "b-zz00zz00"])
    fun `query_build, wait_build and stopBuildId give the same unknown-build answer`(id: String) = runTest {
        assertUnknownBuildMessage(callForText(ToolNames.QUERY_BUILD, mapOf("buildId" to id)), id)
        assertUnknownBuildMessage(callForText(ToolNames.WAIT_BUILD, mapOf("buildId" to id)), id)
        assertUnknownBuildMessage(
            callForText(ToolNames.GRADLE, mapOf("projectRoot" to tempDir.toString(), "stopBuildId" to id)),
            id
        )
    }

    @Test
    fun `stopBuildId on a finished build says it has already finished`() = runTest {
        val id = buildManager.newId()
        buildManager.storeResult(
            FinishedBuild(
                id = id,
                args = GradleInvocationArguments.DEFAULT,
                startTime = Clock.System.now(),
                consoleOutput = "",
                publishedScans = emptyList(),
                testResults = TestResults(emptySet(), emptySet(), emptySet()),
                problemAggregations = emptyMap(),
                taskResults = emptyMap(),
                taskOutputs = emptyMap(),
                outcome = BuildOutcome.Success,
                finishTime = Clock.System.now()
            )
        )

        val text = callForText(ToolNames.GRADLE, mapOf("projectRoot" to tempDir.toString(), "stopBuildId" to id.id))
        assertContains(text, "Build $id has already finished")
    }
}
