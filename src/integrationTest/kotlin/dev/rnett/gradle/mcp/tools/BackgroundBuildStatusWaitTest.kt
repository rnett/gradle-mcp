package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import dev.rnett.gradle.mcp.gradle.BuildId
import dev.rnett.gradle.mcp.gradle.BuildManager
import dev.rnett.gradle.mcp.gradle.GradleInvocationArguments
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import dev.rnett.gradle.mcp.gradle.build.BuildProgress
import dev.rnett.gradle.mcp.gradle.build.BuildStatus
import dev.rnett.gradle.mcp.gradle.build.FinishedBuild
import dev.rnett.gradle.mcp.gradle.build.RunningBuild
import dev.rnett.gradle.mcp.gradle.build.Sequenced
import dev.rnett.gradle.mcp.gradle.build.TestResults
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Method
import io.modelcontextprotocol.kotlin.sdk.types.ProgressNotificationParams
import io.modelcontextprotocol.kotlin.sdk.types.RequestMeta
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ProgressNotification
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.gradle.tooling.CancellationTokenSource
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import kotlin.io.path.absolutePathString
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class BackgroundBuildStatusWaitTest : BaseMcpServerTest() {

    @BeforeEach
    override fun setup() = runTest {
        System.setProperty("gradle.mcp.test.disableSampling", "true")
        super.setup()
    }

    @AfterEach
    override fun cleanup() = runTest {
        System.clearProperty("gradle.mcp.test.disableSampling")
        super.cleanup()
    }

    private fun createMockRunningBuild(
        buildId: BuildId,
        logBuffer: StringBuffer = StringBuffer("Started\n"),
        logLinesFlow: MutableSharedFlow<Sequenced> = MutableSharedFlow(),
        completingTasksFlow: MutableSharedFlow<Sequenced> = MutableSharedFlow(),
        progressFlow: MutableSharedFlow<BuildProgress> = MutableSharedFlow(replay = 1)
    ): RunningBuild {
        return mockk<RunningBuild>(relaxed = true) {
            every { id } returns buildId
            every { isRunning } returns true
            every { hasBuildFinished } returns false
            every { status } returns BuildStatus.Running
            every { startTime } returns Clock.System.now()
            every { args } returns GradleInvocationArguments(additionalArguments = listOf("help"))
            every { this@mockk.logBuffer } returns logBuffer
            every { stop() } returns Unit
            every { cancellationTokenSource } returns mockk<CancellationTokenSource>()
            every { logLines } returns logLinesFlow.asSharedFlow()
            every { completingTasks } returns completingTasksFlow.asSharedFlow()
            every { completedTaskPaths } answers { emptySet() }
            every { consoleOutput } answers { logBuffer.toString() }
            every { consoleOutputLines } answers { logBuffer.toString().lines() }
            every { progressTracker } returns mockk {
                every { progress } returns progressFlow.asSharedFlow()
            }
        }
    }

    @Test
    fun `wait_build with no condition defaults to waiting for finish`() = runTest {
        val buildManager = server.koin.get<BuildManager>()
        val buildId = buildManager.newId()

        val runningBuild = createMockRunningBuild(buildId)
        val mockFinishedBuild = FinishedBuild(
            id = buildId,
            startTime = Clock.System.now(),
            args = GradleInvocationArguments(additionalArguments = listOf("help")),
            consoleOutput = "SUCCESS",
            publishedScans = emptyList(),
            testResults = TestResults.EMPTY,
            problemAggregations = emptyMap(),
            outcome = BuildOutcome.Success,
            finishTime = Clock.System.now()
        )

        val finishDeferred = CompletableDeferred<FinishedBuild>()
        coEvery { runningBuild.awaitFinished() } coAnswers {
            finishDeferred.await()
        }

        buildManager.registerBuild(runningBuild)

        launch {
            delay(500.milliseconds)
            buildManager.storeResult(mockFinishedBuild)
            finishDeferred.complete(mockFinishedBuild)
        }

        val startTime = testScheduler.currentTime
        val statusCall = server.client.callTool(
            ToolNames.WAIT_BUILD, buildJsonObject {
                put("buildId", buildId.toString())
                // timeout is now optional
            }
        ) as CallToolResult
        val duration = testScheduler.currentTime - startTime

        assert(duration >= 500)
        val statusText = statusCall.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        assertTrue(statusText.contains("Build finished"), "Expected status text to contain 'Build finished', but was: $statusText")
    }

    @Test
    fun `wait_build returns immediately if build already finished and no condition`() = runTest {
        val buildManager = server.koin.get<BuildManager>()
        val buildId = buildManager.newId()

        val mockFinishedBuild = FinishedBuild(
            id = buildId,
            startTime = Clock.System.now(),
            args = GradleInvocationArguments(additionalArguments = listOf("help")),
            consoleOutput = "SUCCESS",
            publishedScans = emptyList(),
            testResults = TestResults.EMPTY,
            problemAggregations = emptyMap(),
            outcome = BuildOutcome.Success,
            finishTime = Clock.System.now()
        )

        buildManager.storeResult(mockFinishedBuild)

        val startTime = testScheduler.currentTime
        val statusCall = server.client.callTool(
            ToolNames.WAIT_BUILD, buildJsonObject {
                put("buildId", buildId.toString())
            }
        ) as CallToolResult
        val duration = testScheduler.currentTime - startTime

        assert(duration < 100)
        val statusText = statusCall.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        assertTrue(statusText.contains("Build finished"), "Expected status text to contain 'Build finished', but was: $statusText")
    }

    @Test
    fun `wait_build returns immediately if build already finished and condition met`() = runTest {
        val buildManager = server.koin.get<BuildManager>()
        val buildId = buildManager.newId()

        val mockFinishedBuild = FinishedBuild(
            id = buildId,
            startTime = Clock.System.now(),
            args = GradleInvocationArguments(additionalArguments = listOf("help")),
            consoleOutput = "Ready to go",
            publishedScans = emptyList(),
            testResults = TestResults.EMPTY,
            problemAggregations = emptyMap(),
            outcome = BuildOutcome.Success,
            finishTime = Clock.System.now()
        )

        buildManager.storeResult(mockFinishedBuild)

        val startTime = testScheduler.currentTime
        val statusCall = server.client.callTool(
            ToolNames.WAIT_BUILD, buildJsonObject {
                put("buildId", buildId.toString())
                put("waitFor", "Ready")
            }
        ) as CallToolResult
        val duration = testScheduler.currentTime - startTime

        assert(duration < 100)
        val statusText = statusCall.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        assertTrue(statusText.contains("Build finished"), "Expected status text to contain 'Build finished', but was: $statusText")
    }

    @Test
    fun `wait_build waits for completion`() = runTest {
        val buildManager = server.koin.get<BuildManager>()
        val buildId = buildManager.newId()

        val runningBuild = createMockRunningBuild(buildId)
        coEvery { runningBuild.awaitFinished() } returns FinishedBuild(
            id = buildId,
            startTime = Clock.System.now(),
            args = GradleInvocationArguments(additionalArguments = listOf("help")),
            consoleOutput = "SUCCESS",
            publishedScans = emptyList(),
            testResults = TestResults.EMPTY,
            problemAggregations = emptyMap(),
            outcome = BuildOutcome.Success,
            finishTime = Clock.System.now()
        )

        buildManager.registerBuild(runningBuild)

        val mockFinishedBuild = FinishedBuild(
            id = buildId,
            startTime = Clock.System.now(),
            args = GradleInvocationArguments(additionalArguments = listOf("help")),
            consoleOutput = "SUCCESS",
            publishedScans = emptyList(),
            testResults = TestResults.EMPTY,
            problemAggregations = emptyMap(),
            outcome = BuildOutcome.Success,
            finishTime = Clock.System.now()
        )

        every { runningBuild.finish(any(), any()) } returns mockFinishedBuild
        coEvery { runningBuild.awaitFinished() } returns mockFinishedBuild
        every { runningBuild.isRunning } returns true
        every { runningBuild.hasBuildFinished } returns false
        every { runningBuild.status } returns BuildOutcome.Success

        every { runningBuild.isRunning } returns false
        every { runningBuild.hasBuildFinished } returns true
        buildManager.storeResult(mockFinishedBuild)

        val statusCall = server.client.callTool(
            ToolNames.WAIT_BUILD, buildJsonObject {
                put("buildId", buildId.toString())
                put("timeout", 2.0)
            }
        ) as CallToolResult

        val statusText = statusCall.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        assertTrue(statusText.contains("Build finished"), "Expected status text to contain 'Build finished', but was: $statusText")
    }
    @Test
    fun `wait_build waits for waitFor`() = runTest {
        val buildManager = server.koin.get<BuildManager>()
        val buildId = buildManager.newId()
        val logBuffer = StringBuffer("Started\n")
        val logLinesFlow = MutableSharedFlow<Sequenced>(replay = 1)

        val runningBuild = createMockRunningBuild(buildId, logBuffer, logLinesFlow)
        coEvery { runningBuild.awaitFinished() } coAnswers { suspendCancellableCoroutine { } }

        buildManager.registerBuild(runningBuild)

        launch {
            delay(500.milliseconds)
            val line = "Ready to go"
            logBuffer.append("$line\n")
            logLinesFlow.emit(Sequenced(1, line))
        }

        val startTime = testScheduler.currentTime
        val statusCall = server.client.callTool(
            ToolNames.WAIT_BUILD, buildJsonObject {
                put("buildId", buildId.toString())
                put("timeout", 2.0)
                put("waitFor", "Ready")
            }
        ) as CallToolResult
        val duration = testScheduler.currentTime - startTime

        assert(duration >= 500)
        assert(duration < 2000)

        val statusText = statusCall.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        assertTrue(statusText.contains("Build is still running"), "Expected status text to contain 'Build is still running', but was: $statusText")
        assert(statusText.contains("Ready to go"))
    }
    @Test
    fun `wait_build returns immediately if waitFor already matches`() = runTest {
        val buildManager = server.koin.get<BuildManager>()
        val buildId = buildManager.newId()
        val logBuffer = StringBuffer("Started\nReady to go\n")
        val logLinesFlow = MutableSharedFlow<Sequenced>(replay = 1)
        logLinesFlow.emit(Sequenced(1, "Ready to go"))

        val runningBuild = createMockRunningBuild(buildId, logBuffer, logLinesFlow)
        coEvery { runningBuild.awaitFinished() } coAnswers { suspendCancellableCoroutine { } }

        buildManager.registerBuild(runningBuild)

        val startTime = testScheduler.currentTime
        val statusCall = server.client.callTool(
            ToolNames.WAIT_BUILD, buildJsonObject {
                put("buildId", buildId.toString())
                put("timeout", 2.0)
                put("waitFor", "Ready")
            }
        ) as CallToolResult
        val duration = testScheduler.currentTime - startTime

        assert(duration < 100)

        val statusText = statusCall.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        assertTrue(statusText.contains("Build is still running"), "Expected status text to contain 'Build is still running', but was: $statusText")
        assert(statusText.contains("Ready to go"))
    }
    @Test
    fun `wait_build waits for waitForTask`() = runTest {
        val buildManager = server.koin.get<BuildManager>()
        val buildId = buildManager.newId()
        val completedTasksFlow = MutableSharedFlow<Sequenced>(replay = 1)
        val completedTaskPaths = AtomicReference(emptySet<String>())
        val taskStateChecked = CompletableDeferred<Unit>()

        val runningBuild = createMockRunningBuild(buildId, completingTasksFlow = completedTasksFlow)
        every { runningBuild.completedTaskPaths } answers {
            taskStateChecked.complete(Unit)
            completedTaskPaths.get()
        }
        coEvery { runningBuild.awaitFinished() } coAnswers { suspendCancellableCoroutine { } }

        buildManager.registerBuild(runningBuild)

        val statusCall = async {
            server.client.callTool(
                ToolNames.WAIT_BUILD, buildJsonObject {
                    put("buildId", buildId.toString())
                    put("timeout", 2.0)
                    put("waitForTask", ":help")
                }
            ) as CallToolResult
        }

        taskStateChecked.await()
        assertFalse(statusCall.isCompleted, "wait_build should remain pending until the requested task completes")

        completedTaskPaths.set(setOf(":help"))
        completedTasksFlow.emit(Sequenced(1, ":help"))

        val statusText = statusCall.await().content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        assertTrue(statusText.contains("Build is still running"), "Expected status text to contain 'Build is still running', but was: $statusText")
    }
    @Test
    fun `wait_build returns immediately if waitForTask already matches`() = runTest {
        val buildManager = server.koin.get<BuildManager>()
        val buildId = buildManager.newId()
        val completedTasksFlow = MutableSharedFlow<Sequenced>(replay = 1)
        completedTasksFlow.emit(Sequenced(1, ":help"))

        val runningBuild = createMockRunningBuild(buildId, completingTasksFlow = completedTasksFlow)
        every { runningBuild.completedTaskPaths } returns setOf(":help")
        coEvery { runningBuild.awaitFinished() } coAnswers { suspendCancellableCoroutine { } }

        buildManager.registerBuild(runningBuild)

        val startTime = testScheduler.currentTime
        val statusCall = server.client.callTool(
            ToolNames.WAIT_BUILD, buildJsonObject {
                put("buildId", buildId.toString())
                put("timeout", 2.0)
                put("waitForTask", ":help")
            }
        ) as CallToolResult
        val duration = testScheduler.currentTime - startTime

        assert(duration < 100)
        val statusText = statusCall.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        assert(statusText.contains("Build is still running"))
    }

    @Test
    fun `wait_build respects afterCall for waitForTask`() = runTest {
        val buildManager = server.koin.get<BuildManager>()
        val buildId = buildManager.newId()
        val completedTasksFlow = MutableSharedFlow<Sequenced>(replay = 1)
        // The awaited task already ran, as in a continuous build's previous cycle.
        completedTasksFlow.emit(Sequenced(1, ":help"))

        val runningBuild = createMockRunningBuild(buildId, completingTasksFlow = completedTasksFlow)
        every { runningBuild.completedTaskPaths } returns setOf(":help")
        every { runningBuild.lastCompletedTaskSequence } returns 1L
        coEvery { runningBuild.awaitFinished() } coAnswers { suspendCancellableCoroutine { } }

        buildManager.registerBuild(runningBuild)

        launch {
            delay(500.milliseconds)
            completedTasksFlow.emit(Sequenced(2, ":help"))
        }

        val startTime = testScheduler.currentTime
        val statusCall = server.client.callTool(
            ToolNames.WAIT_BUILD, buildJsonObject {
                put("buildId", buildId.toString())
                put("timeout", 2.0)
                put("waitForTask", ":help")
                put("afterCall", true)
            }
        ) as CallToolResult
        val duration = testScheduler.currentTime - startTime

        assert(duration >= 500) { "Expected duration >= 500ms, but was $duration" }
        val statusText = statusCall.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        assertTrue(statusText.contains("Build is still running"), "Expected the wait to be met by the new completion, but was: $statusText")
    }

    @Test
    fun `wait_build with afterCall never matches the awaited task completed before the call`() = runTest {
        val buildManager = server.koin.get<BuildManager>()
        val buildId = buildManager.newId()
        val completedTasksFlow = MutableSharedFlow<Sequenced>(replay = 1)
        completedTasksFlow.emit(Sequenced(1, ":help"))

        val runningBuild = createMockRunningBuild(buildId, completingTasksFlow = completedTasksFlow)
        every { runningBuild.completedTaskPaths } returns setOf(":help")
        every { runningBuild.lastCompletedTaskSequence } returns 1L
        coEvery { runningBuild.awaitFinished() } coAnswers { suspendCancellableCoroutine { } }

        buildManager.registerBuild(runningBuild)

        // Nothing completes after the call, so only the wait's own timeout can end it.
        val statusCall = server.client.callTool(
            ToolNames.WAIT_BUILD, buildJsonObject {
                put("buildId", buildId.toString())
                put("timeout", 0.5)
                put("waitForTask", ":help")
                put("afterCall", true)
            }
        ) as CallToolResult

        val statusText = statusCall.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        assertTrue(statusText.contains("Wait timed out"), "The replayed completion from before the call must not satisfy the wait, but was: $statusText")
    }

    @Test
    fun `wait_build with afterCall never matches a line printed before the call`() = runTest {
        val buildManager = server.koin.get<BuildManager>()
        val buildId = buildManager.newId()
        val logBuffer = StringBuffer("Started\nBUILD SUCCESSFUL\n")
        val logLinesFlow = MutableSharedFlow<Sequenced>(replay = 10)
        logLinesFlow.emit(Sequenced(1, "Started"))
        logLinesFlow.emit(Sequenced(2, "BUILD SUCCESSFUL"))

        val runningBuild = createMockRunningBuild(buildId, logBuffer, logLinesFlow)
        every { runningBuild.lastLogLineSequence } returns 2L
        coEvery { runningBuild.awaitFinished() } coAnswers { suspendCancellableCoroutine { } }

        buildManager.registerBuild(runningBuild)

        // Nothing is printed after the call, so only the wait's own timeout can end it.
        val staleCall = server.client.callTool(
            ToolNames.WAIT_BUILD, buildJsonObject {
                put("buildId", buildId.toString())
                put("timeout", 0.5)
                put("waitFor", "BUILD SUCCESSFUL")
                put("afterCall", true)
            }
        ) as CallToolResult
        val staleText = staleCall.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        assertTrue(staleText.contains("Wait timed out"), "The replayed line from before the call must not satisfy the wait, but was: $staleText")

        launch {
            delay(500.milliseconds)
            logBuffer.append("BUILD SUCCESSFUL\n")
            logLinesFlow.emit(Sequenced(3, "BUILD SUCCESSFUL"))
        }

        val freshCall = server.client.callTool(
            ToolNames.WAIT_BUILD, buildJsonObject {
                put("buildId", buildId.toString())
                put("timeout", 5.0)
                put("waitFor", "BUILD SUCCESSFUL")
                put("afterCall", true)
            }
        ) as CallToolResult
        val freshText = freshCall.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        assertTrue(freshText.contains("Build is still running"), "A matching line printed after the call must satisfy the wait, but was: $freshText")
    }

    /**
     * Makes [runningBuild] finish once a wait is waiting on it, after [beforeFinish] records what the build does in between
     * without emitting it, as when the finish wins the race with that emission.
     */
    private fun CoroutineScope.finishOnceWaitedOn(runningBuild: RunningBuild, buildId: BuildId, beforeFinish: () -> Unit = {}) {
        val waitedOn = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<FinishedBuild>()
        coEvery { runningBuild.awaitFinished() } coAnswers {
            waitedOn.complete(Unit)
            finished.await()
        }
        launch {
            waitedOn.await()
            beforeFinish()
            val finishedBuild = FinishedBuild(
                id = buildId,
                startTime = Clock.System.now(),
                args = GradleInvocationArguments(additionalArguments = listOf("help")),
                consoleOutput = runningBuild.consoleOutput.toString(),
                publishedScans = emptyList(),
                testResults = TestResults.EMPTY,
                problemAggregations = emptyMap(),
                outcome = BuildOutcome.Success,
                finishTime = Clock.System.now()
            )
            buildManager.storeResult(finishedBuild)
            finished.complete(finishedBuild)
        }
    }

    private fun mockBuildThatRanHelpBeforeTheCall(buildId: BuildId): RunningBuild {
        val completedTasksFlow = MutableSharedFlow<Sequenced>(replay = 1)
        completedTasksFlow.tryEmit(Sequenced(1, ":help"))
        return createMockRunningBuild(buildId, completingTasksFlow = completedTasksFlow).also {
            every { it.completedTaskPaths } returns setOf(":help")
            every { it.lastCompletedTaskSequence } returns 1L
            every { it.lastCompletionSequence(":help") } returns 1L
        }
    }

    private fun mockBuildThatPrintedSuccessBeforeTheCall(buildId: BuildId, logBuffer: StringBuffer): RunningBuild {
        val logLinesFlow = MutableSharedFlow<Sequenced>(replay = 10)
        logLinesFlow.tryEmit(Sequenced(1, "Started"))
        logLinesFlow.tryEmit(Sequenced(2, "BUILD SUCCESSFUL"))
        return createMockRunningBuild(buildId, logBuffer, logLinesFlow).also {
            every { it.lastLogLineSequence } returns 2L
        }
    }

    private suspend fun callWaitAfterCall(buildId: BuildId, condition: String, value: String): Pair<CallToolResult, String> {
        val result = server.client.callTool(
            ToolNames.WAIT_BUILD, buildJsonObject {
                put("buildId", buildId.toString())
                put("timeout", 5.0)
                put(condition, value)
                put("afterCall", true)
            }
        )
        return result to result.content.filterIsInstance<TextContent>().joinToString { it.text }
    }

    @Test
    fun `wait_build with afterCall reports the build finished without the task when it completed only before the call`() = runTest {
        val buildId = buildManager.newId()
        val runningBuild = mockBuildThatRanHelpBeforeTheCall(buildId)
        finishOnceWaitedOn(runningBuild, buildId)
        buildManager.registerBuild(runningBuild)

        val (result, text) = callWaitAfterCall(buildId, "waitForTask", ":help")

        assertTrue(result.isError == true && text.contains("Build finished without completing task: :help"), "The completion from before the call must not satisfy the wait, but was: $text")
    }

    @Test
    fun `wait_build with afterCall reports the build finished without a match when the line was printed only before the call`() = runTest {
        val buildId = buildManager.newId()
        val runningBuild = mockBuildThatPrintedSuccessBeforeTheCall(buildId, StringBuffer("Started\nBUILD SUCCESSFUL\n"))
        finishOnceWaitedOn(runningBuild, buildId)
        buildManager.registerBuild(runningBuild)

        val (result, text) = callWaitAfterCall(buildId, "waitFor", "BUILD SUCCESSFUL")

        assertTrue(result.isError == true && text.contains("Build finished without matching regex: BUILD SUCCESSFUL"), "The line from before the call must not satisfy the wait, but was: $text")
    }

    @Test
    fun `wait_build with afterCall is met by a task completed after the call when the finish is seen first`() = runTest {
        val buildId = buildManager.newId()
        val runningBuild = mockBuildThatRanHelpBeforeTheCall(buildId)
        finishOnceWaitedOn(runningBuild, buildId) {
            every { runningBuild.lastCompletionSequence(":help") } returns 2L
        }
        buildManager.registerBuild(runningBuild)

        val (result, text) = callWaitAfterCall(buildId, "waitForTask", ":help")

        assertTrue(result.isError != true && text.contains("Build finished with outcome"), "The completion after the call must satisfy the wait, but was: $text")
    }

    @Test
    fun `wait_build with afterCall is met by a line printed after the call when the finish is seen first`() = runTest {
        val buildId = buildManager.newId()
        val logBuffer = StringBuffer("Started\nBUILD SUCCESSFUL\n")
        val runningBuild = mockBuildThatPrintedSuccessBeforeTheCall(buildId, logBuffer)
        finishOnceWaitedOn(runningBuild, buildId) {
            logBuffer.append("BUILD SUCCESSFUL\n")
        }
        buildManager.registerBuild(runningBuild)

        val (result, text) = callWaitAfterCall(buildId, "waitFor", "BUILD SUCCESSFUL")

        assertTrue(result.isError != true && text.contains("Build finished with outcome"), "The line printed after the call must satisfy the wait, but was: $text")
    }

    @Test
    fun `wait_build errors if build finishes without waitFor match`() = runTest {
        val buildManager = server.koin.get<BuildManager>()
        val buildId = buildManager.newId()
        val logBuffer = StringBuffer("Started\n")

        val runningBuild = createMockRunningBuild(buildId, logBuffer)
        every { runningBuild.status } returns BuildStatus.Running
        every { runningBuild.isRunning } returns true
        every { runningBuild.hasBuildFinished } returns false

        val mockFinishedBuild = FinishedBuild(
            id = buildId,
            startTime = Clock.System.now(),
            args = GradleInvocationArguments(additionalArguments = listOf("help")),
            consoleOutput = "Finished",
            publishedScans = emptyList(),
            testResults = TestResults.EMPTY,
            problemAggregations = emptyMap(),
            outcome = BuildOutcome.Success,
            finishTime = Clock.System.now()
        )

        val finishDeferred = CompletableDeferred<FinishedBuild>()
        coEvery { runningBuild.awaitFinished() } coAnswers {
            finishDeferred.await()
        }

        buildManager.registerBuild(runningBuild)

        server.scope.launch {
            delay(1000) // Real time 1s
            buildManager.storeResult(mockFinishedBuild)
            finishDeferred.complete(mockFinishedBuild)
        }

        val statusCall = server.client.callTool(
            ToolNames.WAIT_BUILD, buildJsonObject {
                put("buildId", buildId.toString())
                put("timeout", 5.0)
                put("waitFor", "Ready")
            }
        ) as CallToolResult

        assertTrue(statusCall.isError == true, "Expected an error result")
        val statusText = statusCall.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        println("Status: $statusText")
        assertTrue(statusText.contains("without matching regex: Ready"), "Error message mismatch: $statusText")
    }

    @Test
    fun `gradle with background=true returns immediately without waiting for build to finish`() = runTest {
        val buildId = buildManager.newId()
        val runningBuild = createMockRunningBuild(buildId)
        // awaitFinished() suspends forever — the tool must NOT call it in the background path
        coEvery { runningBuild.awaitFinished() } coAnswers { suspendCancellableCoroutine { } }

        every { provider.runBuild(any(), any(), any(), any(), any(), any()) } returns runningBuild

        val result = server.client.callTool(
            ToolNames.GRADLE, buildJsonObject {
                put("commandLine", buildJsonArray { add("build") })
                put("background", true)
                put("projectRoot", tempDir.absolutePathString())
            }
        ) as CallToolResult

        // If the tool waited for the build to finish, this test would hang/timeout.
        // The fact that it completes proves the background path returns immediately.
        val text = result.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        assertEquals(buildId.toString(), text)
    }

    @Test
    fun `wait_build reports progress while waiting`() = runTest {
        val buildId = buildManager.newId()
        val progressFlow = MutableSharedFlow<BuildProgress>(replay = 10)
        val completingTasksFlow = MutableSharedFlow<Sequenced>(replay = 1)

        val runningBuild = createMockRunningBuild(buildId, progressFlow = progressFlow, completingTasksFlow = completingTasksFlow)
        coEvery { runningBuild.awaitFinished() } coAnswers { suspendCancellableCoroutine { } }

        buildManager.registerBuild(runningBuild)

        val progressNotifications = ConcurrentLinkedQueue<ProgressNotificationParams>()
        val firstProgressReceived = CompletableDeferred<Unit>()
        val secondProgressReceived = CompletableDeferred<Unit>()

        server.client.setNotificationHandler(Method.Defined.NotificationsProgress) { notification: ProgressNotification ->
            val params = notification.params
            progressNotifications.add(params)
            if (params.message?.contains("Doing something") == true) {
                firstProgressReceived.complete(Unit)
            } else if (params.message?.contains("Almost done") == true) {
                secondProgressReceived.complete(Unit)
            }
            CompletableDeferred(Unit)
        }

        val toolCall = async {
            server.client.request<CallToolResult>(
                CallToolRequest(
                    CallToolRequestParams(
                        name = ToolNames.WAIT_BUILD,
                        arguments = buildJsonObject {
                            put("buildId", buildId.toString())
                            put("timeout", 5.0)
                            put("waitForTask", ":targetTask")
                        },
                        meta = RequestMeta(buildJsonObject {
                            put("progressToken", "test-token")
                        })
                    )
                )
            )
        }

        launch {
            progressFlow.emit(BuildProgress(0.5, "Doing something"))
            firstProgressReceived.await()

            progressFlow.emit(BuildProgress(0.8, "Almost done"))
            secondProgressReceived.await()

            every { runningBuild.completedTaskPaths } returns setOf(":targetTask")
            completingTasksFlow.emit(Sequenced(1, ":targetTask"))
        }

        toolCall.await()

        val notifications = progressNotifications.toList()
        assertTrue(notifications.isNotEmpty(), "Should have received progress notifications")
        assertTrue(notifications.any { it.message?.contains("Doing something") == true }, "Should have received 'Doing something' progress")
        assertTrue(notifications.any { it.message?.contains("Almost done") == true }, "Should have received 'Almost done' progress")
    }
}
