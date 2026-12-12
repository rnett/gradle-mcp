package dev.rnett.gradle.mcp.gradle.build

import io.mockk.every
import io.mockk.mockk
import org.gradle.tooling.events.OperationDescriptor
import org.gradle.tooling.events.task.TaskOperationDescriptor
import org.gradle.tooling.events.test.JvmTestKind
import org.gradle.tooling.events.test.JvmTestOperationDescriptor
import org.gradle.tooling.events.test.TestFailureResult
import org.gradle.tooling.events.test.TestFinishEvent
import org.gradle.tooling.events.test.TestOperationResult
import org.gradle.tooling.events.test.TestStartEvent
import org.gradle.tooling.events.test.TestSuccessResult
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** The descriptor tree a JVM test task reports: task, test run, one "Gradle Test Executor" per worker, class suites, tests. */
class TestCollectorTest {

    private val task = mockk<TaskOperationDescriptor> {
        every { taskPath } returns ":test"
        every { parent } returns null
    }
    private val testRun = suite(task, className = null)

    private fun suite(parent: OperationDescriptor, className: String?) = mockk<JvmTestOperationDescriptor> {
        every { this@mockk.parent } returns parent
        every { jvmTestKind } returns JvmTestKind.SUITE
        every { this@mockk.className } returns className
        every { methodName } returns null
        every { displayName } returns (className ?: "suite")
    }

    private fun worker() = suite(testRun, className = null)

    private fun test(worker: JvmTestOperationDescriptor, method: String = "works"): JvmTestOperationDescriptor {
        val classSuite = suite(worker, "com.example.FooTest")
        return mockk {
            every { parent } returns classSuite
            every { jvmTestKind } returns JvmTestKind.ATOMIC
            every { className } returns "com.example.FooTest"
            every { methodName } returns method
            every { displayName } returns method
        }
    }

    private fun TestCollector.start(test: JvmTestOperationDescriptor) = statusChanged(mockk<TestStartEvent> {
        every { descriptor } returns test
        every { eventTime } returns 0L
    })

    private fun TestCollector.finish(test: JvmTestOperationDescriptor, outcome: TestOperationResult) = statusChanged(mockk<TestFinishEvent> {
        every { descriptor } returns test
        every { result } returns outcome
    })

    private fun passed() = mockk<TestSuccessResult> {
        every { startTime } returns 0L
        every { endTime } returns 5L
    }

    private fun failed() = mockk<TestFailureResult> {
        every { startTime } returns 0L
        every { endTime } returns 5L
        every { failures } returns emptyList()
    }

    /** The tests the collector's results make, as `RunningBuild` groups them. */
    private fun TestCollector.Results.tests(): TestResults {
        fun TestCollector.Result.attempt(status: BuildComponentOutcome) =
            TestAttempt(testName, suiteName, output, duration, null, status, metadata, emptyList(), taskPath, attempt)
        return TestResults(passed.map { it.attempt(BuildComponentOutcome.SUCCESS) } + failed.map { it.attempt(BuildComponentOutcome.FAILED) })
    }

    private fun TestCollector.execute(test: JvmTestOperationDescriptor, outcome: TestOperationResult) {
        start(test)
        finish(test, outcome)
    }

    @Test
    fun `two runs of one test name in one worker are two tests`() {
        val collector = TestCollector(captureFailedTestOutput = false, captureAllTestOutput = false)
        val worker = worker()
        collector.execute(test(worker), passed())
        collector.execute(test(worker), failed())

        val results = collector.results(0L)
        assertEquals(listOf("works" to 1), results.passed.map { it.testName to it.attempt })
        assertEquals(listOf("works #2" to 1), results.failed.map { it.testName to it.attempt })
        assertEquals(listOf(":test"), (results.passed + results.failed).map { it.taskPath }.distinct())
        val tests = results.tests()
        assertEquals(2, tests.totalCount)
        assertEquals(0, tests.flaky.size)
    }

    @Test
    fun `runs of one test name in two workers of one task are attempts of one test`() {
        val collector = TestCollector(captureFailedTestOutput = false, captureAllTestOutput = false)
        collector.execute(test(worker()), failed())
        collector.execute(test(worker()), passed())

        val results = collector.results(0L)
        assertEquals(listOf("works" to 1), results.failed.map { it.testName to it.attempt })
        assertEquals(listOf("works" to 2), results.passed.map { it.testName to it.attempt })
        assertEquals(listOf("com.example.FooTest.works"), results.tests().flaky.map { it.fullName })
    }

    @Test
    fun `numbers count per worker so repeats in a later round match their own test`() {
        val collector = TestCollector(captureFailedTestOutput = false, captureAllTestOutput = false)
        val first = worker()
        collector.execute(test(first), failed())
        collector.execute(test(first), failed())
        val second = worker()
        collector.execute(test(second), passed())
        collector.execute(test(second), failed())

        val results = collector.results(0L)
        assertEquals(setOf("works" to 1, "works #2" to 1, "works #2" to 2), results.failed.map { it.testName to it.attempt }.toSet())
        assertEquals(listOf("works" to 2), results.passed.map { it.testName to it.attempt })
    }

    @Test
    fun `a running attempt keeps its number across reads`() {
        val collector = TestCollector(captureFailedTestOutput = false, captureAllTestOutput = false)
        collector.execute(test(worker()), failed())
        val retry = test(worker())
        collector.start(retry)

        assertEquals(listOf("works" to 2), collector.results(0L).inProgress.map { it.testName to it.attempt })
        assertEquals(listOf("works" to 2), collector.results(0L).inProgress.map { it.testName to it.attempt })

        collector.finish(retry, passed())
        assertEquals(listOf("works" to 2), collector.results(0L).passed.map { it.testName to it.attempt })
    }

    @Test
    fun `live counts still count attempts`() {
        val collector = TestCollector(captureFailedTestOutput = false, captureAllTestOutput = false)
        collector.execute(test(worker()), failed())
        collector.execute(test(worker()), passed())

        assertEquals(1, collector.failedCount)
        assertEquals(1, collector.passedCount)
    }
}
