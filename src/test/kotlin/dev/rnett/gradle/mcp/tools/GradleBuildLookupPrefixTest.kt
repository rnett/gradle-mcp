package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.gradle.BuildId
import dev.rnett.gradle.mcp.gradle.BuildManager
import dev.rnett.gradle.mcp.gradle.GradleInvocationArguments
import dev.rnett.gradle.mcp.gradle.build.BuildComponentOutcome
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import dev.rnett.gradle.mcp.gradle.build.Failure
import dev.rnett.gradle.mcp.gradle.build.FailureId
import dev.rnett.gradle.mcp.gradle.build.FinishedBuild
import dev.rnett.gradle.mcp.gradle.build.RunningBuild
import dev.rnett.gradle.mcp.gradle.build.TaskResult
import dev.rnett.gradle.mcp.gradle.build.TestAttempt
import dev.rnett.gradle.mcp.gradle.build.TestResults
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
class GradleBuildLookupPrefixTest {

    private val buildManager = mockk<BuildManager>()
    private val tools = GradleBuildLookupTools(buildManager)

    private fun createSyntheticBuild(): FinishedBuild {
        val id = BuildId(Uuid.random().toString())
        val testResults = TestResults(
            listOf(
                TestAttempt("testOne", "com.example.TestA", "Output A1", 0.1.seconds, null, BuildComponentOutcome.SUCCESS, emptyMap(), emptyList(), taskPath = ":test"),
                TestAttempt("testTwo", "com.example.TestA", "Output A2", 0.2.seconds, null, BuildComponentOutcome.SUCCESS, emptyMap(), emptyList(), taskPath = ":test"),
                TestAttempt("testUnique", "com.example.TestB", "Output B Unique", 0.3.seconds, null, BuildComponentOutcome.SUCCESS, emptyMap(), emptyList(), taskPath = ":test"),
                TestAttempt("DuplicateName", "com.example", "Output Dup 1", 0.4.seconds, null, BuildComponentOutcome.SUCCESS, emptyMap(), emptyList(), taskPath = ":test"),
                TestAttempt("DuplicateName", "com.example", "Output Dup 2", 0.5.seconds, null, BuildComponentOutcome.SUCCESS, emptyMap(), emptyList(), taskPath = ":testIntegration")
            )
        )
        val taskResults = mapOf(
            ":app:compileJava" to TaskResult(":app:compileJava", BuildComponentOutcome.SUCCESS, 1.0.seconds, "Compile output", "org.jetbrains.kotlin.jvm"),
            ":app:processResources" to TaskResult(":app:processResources", BuildComponentOutcome.SUCCESS, 0.5.seconds, "Resources output", "build file 'build.gradle.kts'"),
            ":lib:compileJava" to TaskResult(":lib:compileJava", BuildComponentOutcome.SUCCESS, 0.8.seconds, "Lib compile output")
        )
        return FinishedBuild(
            id = id,
            startTime = Clock.System.now(),
            args = GradleInvocationArguments.DEFAULT,
            consoleOutput = "Synthetic build console",
            publishedScans = emptyList(),
            testResults = testResults,
            problemAggregations = emptyMap(),
            taskResults = taskResults,
            outcome = BuildOutcome.Success,
            finishTime = Clock.System.now()
        )
    }

    private fun buildWith(
        taskResults: Map<String, TaskResult> = emptyMap(),
        testResults: TestResults = TestResults.EMPTY
    ): FinishedBuild {
        val id = BuildId(Uuid.random().toString())
        return FinishedBuild(
            id = id,
            startTime = Clock.System.now(),
            args = GradleInvocationArguments.DEFAULT,
            consoleOutput = "Synthetic build console",
            publishedScans = emptyList(),
            testResults = testResults,
            problemAggregations = emptyMap(),
            taskResults = taskResults,
            outcome = BuildOutcome.Success,
            finishTime = Clock.System.now()
        )
    }

    @Test
    fun `test exact test match still works`() = runTest {
        val build = createSyntheticBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TESTS,
            query = "com.example.TestB.testUnique"
        )

        val output = tools.getTestsOutput(build, args)
        assertContains(output, "com.example.TestB.testUnique - SUCCESS")
        assertContains(output, "Output B Unique")
        // Should NOT have the prefix match note
        assertEquals(false, output.contains("Note: Showing details for unique prefix match"))
    }

    @Test
    fun `the same test in two tasks is listed per task and asks for a task path`() = runTest {
        val build = createSyntheticBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TESTS,
            query = "com.example.DuplicateName"
        )

        val output = tools.getTestsOutput(build, args)
        assertContains(output, "Test 'com.example.DuplicateName' ran in more than one task:")
        assertContains(output, "com.example.DuplicateName | SUCCESS | 400ms | :test")
        assertContains(output, "com.example.DuplicateName | SUCCESS | 500ms | :testIntegration")
        assertContains(output, "Pass `taskPath` to view one.")
        assertFalse(output.contains("Output Dup"))
    }

    @Test
    fun `the same test in two tasks stays two tests`() {
        val build = createSyntheticBuild()
        assertEquals(5, build.testResults.totalCount)
        assertEquals(2, build.testResults.tests.count { it.fullName == "com.example.DuplicateName" })
        assertTrue(build.testResults.tests.all { it.attempts.size == 1 })
    }

    @Test
    fun `an exact task path picks one task's run of a test`() = runTest {
        val build = createSyntheticBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TESTS,
            query = "com.example.DuplicateName",
            taskPath = ":test"
        )

        val output = tools.getTestsOutput(build, args)
        assertContains(output, "com.example.DuplicateName - SUCCESS")
        assertContains(output, "Output Dup 1")
        assertFalse(output.contains("Output Dup 2"))
        assertFalse(output.contains("Note: Showing details for unique prefix match"))
    }

    @Test
    fun `test unique test prefix match`() = runTest {
        val build = createSyntheticBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TESTS,
            query = "com.example.TestB"
        )

        val output = tools.getTestsOutput(build, args)
        assertContains(output, "Note: Showing details for unique prefix match: com.example.TestB.testUnique")
        assertContains(output, "com.example.TestB.testUnique - SUCCESS")
        assertContains(output, "Output B Unique")
    }

    @Test
    fun `test list tests for specific task`() = runTest {
        val build = createSyntheticBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TESTS,
            taskPath = ":test",
            query = ""
        )

        val output = tools.getTestsOutput(build, args)
        // The exact path wins over the longer :testIntegration it prefixes.
        assertContains(output, "Total matching results: 4")
        assertContains(output, "Test | Outcome | Duration | Task | Metadata")
        assertContains(output, "com.example.TestA.testOne | SUCCESS | 100ms | :test | {}")
        assertContains(output, "com.example.TestB.testUnique | SUCCESS | 300ms | :test | {}")
        assertFalse(output.contains(":testIntegration"))
    }

    @Test
    fun `a task path prefix matches longer paths when no task has it exactly`() = runTest {
        val build = createSyntheticBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TESTS,
            taskPath = ":testInt"
        )

        val output = tools.getTestsOutput(build, args)
        assertContains(output, "Total matching results: 1")
        assertContains(output, "com.example.DuplicateName | SUCCESS | 500ms | :testIntegration")
    }

    @Test
    fun `test ambiguous test prefix match`() = runTest {
        val build = createSyntheticBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TESTS,
            query = "com.example.TestA"
        )

        val output = tools.getTestsOutput(build, args)
        assertContains(output, "Multiple tests match prefix 'com.example.TestA':")
        assertContains(output, "com.example.TestA.testOne | SUCCESS")
        assertContains(output, "com.example.TestA.testTwo | SUCCESS")
    }

    @Test
    fun `a unique prefix in one task expands the test`() = runTest {
        val build = createSyntheticBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TESTS,
            query = "com.example.Dup",
            taskPath = ":testIntegration"
        )

        val output = tools.getTestsOutput(build, args)
        assertContains(output, "Note: Showing details for unique prefix match: com.example.DuplicateName")
        assertContains(output, "Output Dup 2")
    }

    @Test
    fun `test test not found with suite-based fallback`() = runTest {
        val build = createSyntheticBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TESTS,
            query = "com.example.TestA.nonExistent"
        )

        val output = tools.getTestsOutput(build, args)
        assertContains(output, "Test not found: com.example.TestA.nonExistent")
        assertContains(output, "Other tests in suite 'com.example.TestA':")
        assertContains(output, "  - com.example.TestA.testOne")
        assertContains(output, "  - com.example.TestA.testTwo")
    }

    @Test
    fun `test test not found with substring matches`() = runTest {
        val build = createSyntheticBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TESTS,
            query = "testOne"
        )

        val output = tools.getTestsOutput(build, args)
        assertContains(output, "Test not found: testOne")
        assertContains(output, "Tests containing 'testOne':")
        assertContains(output, "  - com.example.TestA.testOne")
    }

    @Test
    fun `test test not found for finished build`() = runTest {
        val build = createSyntheticBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TESTS,
            query = "DefinitelyNotThere"
        )

        val output = tools.getTestsOutput(build, args)
        assertContains(output, "Test not found: DefinitelyNotThere")
    }

    @Test
    fun `test test not found for running build`() = runTest {
        val buildId = BuildId(Uuid.random().toString())
        val build = mockk<RunningBuild> {
            every { id } returns buildId
            every { testResults } returns TestResults.EMPTY
            every { isRunning } returns true
        }

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = buildId,
            kind = GradleBuildLookupTools.QueryKind.TESTS,
            query = "Any"
        )

        val output = tools.getTestsOutput(build, args)
        println("Output: $output")
        assertContains(output, "Test not found: Any")
        assertContains(output, "The build is still running, so it may not have been executed yet.")
    }

    @Test
    fun `test unique task prefix match`() = runTest {
        val build = createSyntheticBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TASKS,
            query = ":app:process"
        )

        val output = tools.getTasksOutput(build, args)
        assertContains(output, "Note: Showing details for unique prefix match: :app:processResources")
        assertContains(output, "Task: :app:processResources")
        assertContains(output, "Resources output")
    }

    @Test
    fun `test ambiguous task prefix match`() = runTest {
        val build = createSyntheticBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TASKS,
            query = ":app"
        )

        val output = tools.getTasksOutput(build, args)
        assertContains(output, "Multiple tasks match prefix ':app':")
        assertContains(output, ":app:compileJava (org.jetbrains.kotlin.jvm) | SUCCESS")
        assertContains(output, ":app:processResources (build file 'build.gradle.kts') | SUCCESS")
    }

    @Test
    fun `test task details show provenance when present`() = runTest {
        val build = createSyntheticBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TASKS,
            query = ":app:compileJava"
        )

        val output = tools.getTasksOutput(build, args)
        assertContains(output, "Task: :app:compileJava")
        assertContains(output, "Provenance: org.jetbrains.kotlin.jvm")
    }

    @Test
    fun `test task details show script provenance when present`() = runTest {
        val build = createSyntheticBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TASKS,
            query = ":app:processResources"
        )

        val output = tools.getTasksOutput(build, args)
        assertContains(output, "Task: :app:processResources")
        assertContains(output, "Provenance: build file 'build.gradle.kts'")
    }

    @Test
    fun `test task details omit provenance when absent`() = runTest {
        val build = createSyntheticBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TASKS,
            query = ":lib:compileJava"
        )

        val output = tools.getTasksOutput(build, args)
        assertContains(output, "Task: :lib:compileJava")
        assertTrue(!output.contains("Provenance:"))
    }

    @Test
    fun `test task summary list shows inline provenance when present`() = runTest {
        val build = createSyntheticBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TASKS,
            query = ""
        )

        val output = tools.getTasksOutput(build, args)
        assertContains(output, "Task Path | Outcome | Duration")
        assertContains(output, ":app:compileJava (org.jetbrains.kotlin.jvm) | SUCCESS")
        assertContains(output, ":app:processResources (build file 'build.gradle.kts') | SUCCESS")
        assertContains(output, ":lib:compileJava | SUCCESS")
    }

    @Test
    fun `test details for test task with no output shows summary`() = runTest {
        val id = BuildId(Uuid.random().toString())
        val build = FinishedBuild(
            id = id,
            startTime = Clock.System.now(),
            args = GradleInvocationArguments.DEFAULT,
            consoleOutput = "",
            publishedScans = emptyList(),
            testResults = TestResults.EMPTY,
            problemAggregations = emptyMap(),
            taskResults = mapOf(":test" to TaskResult(":test", BuildComponentOutcome.FAILED, 1.0.seconds, null)),
            outcome = BuildOutcome.Success,
            finishTime = Clock.System.now()
        )

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TASKS,
            query = ":test"
        )

        val output = tools.getTasksOutput(build, args)
        assertContains(output, "No output captured for this task.")
        // Should NOT show test summary because relatedTests is empty
        assertTrue(!output.contains("Tests:"))
        assertTrue(!output.contains("To see full output"))
    }

    @Test
    fun `test details for test task with failed tests shows summary`() = runTest {
        val id = BuildId(Uuid.random().toString())
        val testResult = TestAttempt(
            testName = "testFail",
            suiteName = "com.example.MyTest",
            consoleOutput = "Test failure output",
            executionDuration = 0.5.seconds,
            failures = listOf(Failure(FailureId("f1"), "Expected true but was false", "Details", emptyList(), emptyMap())),
            status = BuildComponentOutcome.FAILED,
            metadata = emptyMap(),
            attachments = emptyList(),
            taskPath = ":test"
        )
        val build = FinishedBuild(
            id = id,
            startTime = Clock.System.now(),
            args = GradleInvocationArguments.DEFAULT,
            consoleOutput = "",
            publishedScans = emptyList(),
            testResults = TestResults(listOf(testResult)),
            problemAggregations = emptyMap(),
            taskResults = mapOf(":test" to TaskResult(":test", BuildComponentOutcome.FAILED, 1.0.seconds, "Task console output")),
            outcome = BuildOutcome.Success,
            finishTime = Clock.System.now()
        )

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TASKS,
            query = ":test"
        )

        val output = tools.getTasksOutput(build, args)
        // Order: Tests before Output
        assertTrue(output.indexOf("Tests: 1") < output.indexOf("Output:"))
        assertContains(output, "Tests: 1 (0 passed, 1 failed, 0 skipped)")
        assertContains(output, "To list all tests for this task, use `query_build(kind='TESTS', query='')` and check filtering.")
        assertContains(output, "Output:")
        assertContains(output, "Task console output")

        // Should NOT show failure summaries or test console output in task details anymore
        assertTrue(!output.contains("Failed Test Summaries"))
        assertTrue(!output.contains("Test failure output"))
    }

    @Test
    fun `test summary for test tasks shows pointer`() = runTest {
        val id = BuildId(Uuid.random().toString())
        val testResult = TestAttempt(
            testName = "test1",
            suiteName = "com.example.MyTest",
            consoleOutput = null,
            executionDuration = 0.1.seconds,
            failures = null,
            status = BuildComponentOutcome.SUCCESS,
            metadata = emptyMap(),
            attachments = emptyList(),
            taskPath = ":test"
        )
        val build = FinishedBuild(
            id = id,
            startTime = Clock.System.now(),
            args = GradleInvocationArguments.DEFAULT,
            consoleOutput = "",
            publishedScans = emptyList(),
            testResults = TestResults(listOf(testResult)),
            problemAggregations = emptyMap(),
            taskResults = mapOf(":test" to TaskResult(":test", BuildComponentOutcome.SUCCESS, 1.0.seconds, null)),
            outcome = BuildOutcome.Success,
            finishTime = Clock.System.now()
        )

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TASKS,
            query = ":"
        )

        val output = tools.getTasksOutput(build, args)
        println("Output: $output")
        assertContains(output, "Tests: 1 (1 passed, 0 failed, 0 skipped)")
    }

    @Test
    fun `test console regex filtering`() = runTest {
        val id = BuildId(Uuid.random().toString())
        val consoleOutput = """
            |Line 1: INFO Starting build
            |Line 2: ERROR Something went wrong
            |Line 3: INFO Processing
            |Line 4: ERROR Another error
            |Line 5: INFO Build complete
        """.trimMargin()
        val build = FinishedBuild(
            id = id,
            startTime = Clock.System.now(),
            args = GradleInvocationArguments.DEFAULT,
            consoleOutput = consoleOutput,
            publishedScans = emptyList(),
            testResults = TestResults.EMPTY,
            problemAggregations = emptyMap(),
            taskResults = emptyMap(),
            outcome = BuildOutcome.Success,
            finishTime = Clock.System.now()
        )

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.CONSOLE,
            query = "ERROR"
        )

        val output = tools.getConsoleOutput(build, args)
        assertContains(output, "2: Line 2: ERROR Something went wrong")
        assertContains(output, "4: Line 4: ERROR Another error")
        // Should NOT contain non-matching lines
        assertEquals(false, output.contains("Line 1"))
        assertEquals(false, output.contains("Line 3"))
        assertEquals(false, output.contains("Line 5"))
    }

    @Test
    fun `test console tail-first pagination`() = runTest {
        val id = BuildId(Uuid.random().toString())
        val lines = (1..50).joinToString("\n") { "Line $it" }
        val build = FinishedBuild(
            id = id,
            startTime = Clock.System.now(),
            args = GradleInvocationArguments.DEFAULT,
            consoleOutput = lines,
            publishedScans = emptyList(),
            testResults = TestResults.EMPTY,
            problemAggregations = emptyMap(),
            taskResults = emptyMap(),
            outcome = BuildOutcome.Success,
            finishTime = Clock.System.now()
        )

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.CONSOLE,
            query = null
        )

        val output = tools.getConsoleOutput(build, args)
        // Should show last 20 lines (default limit)
        assertContains(output, "Line 50")
        assertContains(output, "Line 31")
        // Should NOT contain early lines
        assertEquals(false, output.contains("Line 1"))
        assertEquals(false, output.contains("Line 30"))
        // Should indicate it's showing the tail
        assertContains(output, "lines 31 to 50 of 50")
    }

    @Test
    fun `test console head pagination with offset`() = runTest {
        val id = BuildId(Uuid.random().toString())
        val lines = (1..50).joinToString("\n") { "Line $it" }
        val build = FinishedBuild(
            id = id,
            startTime = Clock.System.now(),
            args = GradleInvocationArguments.DEFAULT,
            consoleOutput = lines,
            publishedScans = emptyList(),
            testResults = TestResults.EMPTY,
            problemAggregations = emptyMap(),
            taskResults = emptyMap(),
            outcome = BuildOutcome.Success,
            finishTime = Clock.System.now()
        )

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.CONSOLE,
            query = null,
            pagination = GradleBuildLookupTools.QueryPagination(offset = 10, limit = 10)
        )

        val output = tools.getConsoleOutput(build, args)
        // Should show lines 11-20 (offset 10, limit 10)
        assertContains(output, "Line 11")
        assertContains(output, "Line 20")
        // Should NOT contain lines outside the range
        assertEquals(false, output.contains("Line 10"))
        assertEquals(false, output.contains("Line 21"))
    }

    @Test
    fun `test exact task path expands despite longer prefix siblings`() = runTest {
        val build = buildWith(
            taskResults = mapOf(
                ":app:assemble" to TaskResult(":app:assemble", BuildComponentOutcome.SUCCESS, 1.0.seconds, "Assemble output"),
                ":app:assembleRelease" to TaskResult(":app:assembleRelease", BuildComponentOutcome.SUCCESS, 2.0.seconds, "Release output")
            )
        )

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TASKS,
            query = ":app:assemble"
        )

        val output = tools.getTasksOutput(build, args)
        assertContains(output, "Task: :app:assemble")
        assertContains(output, "Assemble output")
        assertFalse(output.contains("Note: Showing details for unique prefix match"))
        assertFalse(output.contains("Multiple tasks match"))
        assertFalse(output.contains(":app:assembleRelease"))
    }

    @Test
    fun `test ambiguous task prefix still lists when no exact match exists`() = runTest {
        val build = buildWith(
            taskResults = mapOf(
                ":app:compileA" to TaskResult(":app:compileA", BuildComponentOutcome.SUCCESS, 1.0.seconds, null),
                ":app:compileB" to TaskResult(":app:compileB", BuildComponentOutcome.SUCCESS, 1.0.seconds, null)
            )
        )

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TASKS,
            query = ":app:compile"
        )

        val output = tools.getTasksOutput(build, args)
        assertContains(output, "Multiple tasks match prefix ':app:compile'")
        assertContains(output, ":app:compileA")
        assertContains(output, ":app:compileB")
    }

    @Test
    fun `test exact test name expands despite longer prefix siblings`() = runTest {
        val build = buildWith(
            testResults = TestResults(
                listOf(
                    TestAttempt("testBar", "com.example.FooTest", "Bar output", 0.1.seconds, null, BuildComponentOutcome.SUCCESS, emptyMap(), emptyList(), taskPath = ":test"),
                    TestAttempt("testBarBaz", "com.example.FooTest", "Baz output", 0.2.seconds, null, BuildComponentOutcome.SUCCESS, emptyMap(), emptyList(), taskPath = ":test")
                )
            )
        )

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TESTS,
            query = "com.example.FooTest.testBar"
        )

        val output = tools.getTestsOutput(build, args)
        assertContains(output, "com.example.FooTest.testBar - SUCCESS")
        assertContains(output, "Bar output")
        assertFalse(output.contains("Note: Showing details for unique prefix match"))
        assertFalse(output.contains("Multiple tests match"))
        assertFalse(output.contains("testBarBaz"))
    }

    private fun flakyBuild(): FinishedBuild {
        val failure = Failure(FailureId("f-flaky"), "expected: <true> but was: <false>\n\tat FooTest", "Details", emptyList(), emptyMap())
        return buildWith(
            taskResults = mapOf(":test" to TaskResult(":test", BuildComponentOutcome.SUCCESS, 1.0.seconds, null)),
            testResults = TestResults(
                listOf(
                    TestAttempt("testBar", "com.example.FooTest", "First attempt output", 0.3.seconds, listOf(failure), BuildComponentOutcome.FAILED, emptyMap(), emptyList(), taskPath = ":test", attempt = 1),
                    TestAttempt("testBar", "com.example.FooTest", "Second attempt output", 0.1.seconds, null, BuildComponentOutcome.SUCCESS, emptyMap(), emptyList(), taskPath = ":test", attempt = 2),
                    TestAttempt("testBarBaz", "com.example.FooTest", "Baz output", 0.2.seconds, null, BuildComponentOutcome.SUCCESS, emptyMap(), emptyList(), taskPath = ":test")
                )
            )
        )
    }

    @Test
    fun `an opened retried test lists each attempt then shows each in full`() = runTest {
        val build = flakyBuild()

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TESTS,
            query = "com.example.FooTest.testBar"
        )

        val output = tools.getTestsOutput(build, args)
        assertContains(output, "com.example.FooTest.testBar - FLAKY")
        assertContains(output, "Duration: 400ms over 2 attempts")
        assertContains(output, "  Attempt 1: FAILED | 300ms | expected: <true> but was: <false>")
        assertContains(output, "  Attempt 2: SUCCESS | 100ms")
        val first = output.indexOf("--- Attempt 1 of 2: FAILED ---")
        val second = output.indexOf("--- Attempt 2 of 2: SUCCESS ---")
        assertTrue(first in 0..<second, output)
        assertTrue(output.indexOf("First attempt output") in first..second)
        assertTrue(output.indexOf("f-flaky - expected") in first..second)
        assertTrue(output.indexOf("Second attempt output") > second)
    }

    @Test
    fun `the tests list shows a retried test once with its derived outcome and summed duration`() = runTest {
        val build = flakyBuild()

        val output = tools.getTestsOutput(build, GradleBuildLookupTools.QueryBuildArgs(buildId = build.id, kind = GradleBuildLookupTools.QueryKind.TESTS))
        assertContains(output, "Total matching results: 2")
        assertContains(output, "com.example.FooTest.testBar | FLAKY | 400ms | :test")

        val flakyOnly = tools.getTestsOutput(
            build,
            GradleBuildLookupTools.QueryBuildArgs(buildId = build.id, kind = GradleBuildLookupTools.QueryKind.TESTS, outcome = BuildComponentOutcome.FLAKY)
        )
        assertContains(flakyOnly, "Total matching results: 1")
        assertContains(flakyOnly, "com.example.FooTest.testBar | FLAKY")

        val failedOnly = tools.getTestsOutput(
            build,
            GradleBuildLookupTools.QueryBuildArgs(buildId = build.id, kind = GradleBuildLookupTools.QueryKind.TESTS, outcome = BuildComponentOutcome.FAILED)
        )
        assertContains(failedOnly, "Total matching results: 0")
    }

    @Test
    fun `the task view counts a retried test once as flaky`() = runTest {
        val build = flakyBuild()

        val output = tools.getTasksOutput(build, GradleBuildLookupTools.QueryBuildArgs(buildId = build.id, kind = GradleBuildLookupTools.QueryKind.TASKS, query = ":test"))
        assertContains(output, "Tests: 2 (1 passed, 0 failed, 0 skipped, 1 flaky)")
    }

    @Test
    fun `the summary counts flaky tests apart from failed ones and lists them`() = runTest {
        val build = flakyBuild()

        val output = build.toOutputString()
        assertContains(output, "Tests:      2")
        assertContains(output, "  Passed:   1")
        assertContains(output, "  Failed:   0")
        assertContains(output, "  Flaky:    1")
        assertContains(output, "  Flaky tests, which failed and also passed when retried:\n  - com.example.FooTest\n    - testBar")
        // A flaky test's failure isn't a build failure.
        assertTrue(build.allFailures.isEmpty())
    }

    @Test
    fun `the summary shows no flaky line without flaky tests`() = runTest {
        val output = createSyntheticBuild().toOutputString()
        assertFalse(output.contains("Flaky"))
    }

    @Test
    fun `an opened skipped test says gradle doesn't report why and others don't`() = runTest {
        val failure = Failure(FailureId("f-fail"), "boom", "Details", emptyList(), emptyMap())
        val build = buildWith(
            testResults = TestResults(
                listOf(
                    TestAttempt("skipped", "com.example.FooTest", "", 0.seconds, null, BuildComponentOutcome.SKIPPED, emptyMap(), emptyList(), taskPath = ":test"),
                    TestAttempt("passed", "com.example.FooTest", "", 0.1.seconds, null, BuildComponentOutcome.SUCCESS, emptyMap(), emptyList(), taskPath = ":test"),
                    TestAttempt("failed", "com.example.FooTest", "", 0.1.seconds, listOf(failure), BuildComponentOutcome.FAILED, emptyMap(), emptyList(), taskPath = ":test")
                )
            )
        )
        val note = "Gradle doesn't report why a test was skipped"
        fun open(name: String) = tools.getTestsOutput(
            build,
            GradleBuildLookupTools.QueryBuildArgs(buildId = build.id, kind = GradleBuildLookupTools.QueryKind.TESTS, query = "com.example.FooTest.$name")
        )

        val skipped = open("skipped")
        assertContains(skipped, "com.example.FooTest.skipped - SKIPPED\n$note")
        assertFalse(open("passed").contains(note))
        assertFalse(open("failed").contains(note))
    }

    @Test
    fun `test ambiguous test prefix still lists when no exact match exists`() = runTest {
        val build = buildWith(
            testResults = TestResults(
                listOf(
                    TestAttempt("testBarA", "com.example.FooTest", "Output A", 0.1.seconds, null, BuildComponentOutcome.SUCCESS, emptyMap(), emptyList(), taskPath = ":test"),
                    TestAttempt("testBarB", "com.example.FooTest", "Output B", 0.2.seconds, null, BuildComponentOutcome.SUCCESS, emptyMap(), emptyList(), taskPath = ":test")
                )
            )
        )

        val args = GradleBuildLookupTools.QueryBuildArgs(
            buildId = build.id,
            kind = GradleBuildLookupTools.QueryKind.TESTS,
            query = "com.example.FooTest.testBar"
        )

        val output = tools.getTestsOutput(build, args)
        assertContains(output, "Multiple tests match prefix 'com.example.FooTest.testBar'")
        assertContains(output, "com.example.FooTest.testBarA")
        assertContains(output, "com.example.FooTest.testBarB")
    }
}
