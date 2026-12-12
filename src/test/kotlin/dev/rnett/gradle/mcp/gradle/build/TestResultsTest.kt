package dev.rnett.gradle.mcp.gradle.build

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds

class TestResultsTest {

    private fun attempt(
        outcome: BuildComponentOutcome,
        number: Int = 1,
        name: String = "works",
        taskPath: String? = ":test",
        failures: List<Failure>? = null
    ) = TestAttempt(name, "com.example.FooTest", null, 10.milliseconds, failures, outcome, emptyMap(), emptyList(), taskPath, number)

    private fun statusOf(vararg outcomes: BuildComponentOutcome): BuildComponentOutcome =
        TestResult(outcomes.mapIndexed { i, outcome -> attempt(outcome, i + 1) }).status

    @Test
    fun `a test with one attempt has that attempt's outcome`() {
        for (outcome in listOf(BuildComponentOutcome.SUCCESS, BuildComponentOutcome.FAILED, BuildComponentOutcome.SKIPPED, BuildComponentOutcome.CANCELLED, BuildComponentOutcome.IN_PROGRESS)) {
            assertEquals(outcome, statusOf(outcome))
        }
    }

    @Test
    fun `a failure and a success make a test flaky in either order`() {
        assertEquals(BuildComponentOutcome.FLAKY, statusOf(BuildComponentOutcome.FAILED, BuildComponentOutcome.SUCCESS))
        assertEquals(BuildComponentOutcome.FLAKY, statusOf(BuildComponentOutcome.SUCCESS, BuildComponentOutcome.FAILED))
        assertEquals(BuildComponentOutcome.FLAKY, statusOf(BuildComponentOutcome.FAILED, BuildComponentOutcome.FAILED, BuildComponentOutcome.SUCCESS))
    }

    @Test
    fun `a test that failed every time is failed`() {
        assertEquals(BuildComponentOutcome.FAILED, statusOf(BuildComponentOutcome.FAILED, BuildComponentOutcome.FAILED, BuildComponentOutcome.FAILED))
    }

    @Test
    fun `a test that passed twice, as a class retry reruns it, is passed`() {
        assertEquals(BuildComponentOutcome.SUCCESS, statusOf(BuildComponentOutcome.SUCCESS, BuildComponentOutcome.SUCCESS))
    }

    @Test
    fun `a retry cut off by a cancel leaves the test failed`() {
        assertEquals(BuildComponentOutcome.FAILED, statusOf(BuildComponentOutcome.FAILED, BuildComponentOutcome.CANCELLED))
        assertEquals(BuildComponentOutcome.FAILED, statusOf(BuildComponentOutcome.FAILED, BuildComponentOutcome.IN_PROGRESS))
    }

    @Test
    fun `without a failure a test takes its last attempt's outcome`() {
        assertEquals(BuildComponentOutcome.SKIPPED, statusOf(BuildComponentOutcome.SUCCESS, BuildComponentOutcome.SKIPPED))
        assertEquals(BuildComponentOutcome.SUCCESS, statusOf(BuildComponentOutcome.SKIPPED, BuildComponentOutcome.SUCCESS))
    }

    @Test
    fun `attempts are grouped by task, suite and name and ordered by attempt number`() {
        val results = TestResults(
            listOf(
                attempt(BuildComponentOutcome.SUCCESS, number = 2),
                attempt(BuildComponentOutcome.FAILED, number = 1),
                attempt(BuildComponentOutcome.SUCCESS, taskPath = ":other"),
                attempt(BuildComponentOutcome.SUCCESS, name = "works #2")
            )
        )

        assertEquals(3, results.totalCount)
        val retried = results.tests.single { it.taskPath == ":test" && it.testName == "works" }
        assertEquals(listOf(1, 2), retried.attempts.map { it.attempt })
        assertEquals(BuildComponentOutcome.FLAKY, retried.status)
        assertEquals(20.milliseconds, retried.executionDuration)
    }

    @Test
    fun `the buckets partition the tests`() {
        val results = TestResults(
            listOf(
                attempt(BuildComponentOutcome.SUCCESS, name = "passes"),
                attempt(BuildComponentOutcome.SKIPPED, name = "skipped"),
                attempt(BuildComponentOutcome.FAILED, 1, name = "alwaysFails"),
                attempt(BuildComponentOutcome.FAILED, 2, name = "alwaysFails"),
                attempt(BuildComponentOutcome.FAILED, 1, name = "flaky"),
                attempt(BuildComponentOutcome.SUCCESS, 2, name = "flaky"),
                attempt(BuildComponentOutcome.CANCELLED, name = "cancelled"),
                attempt(BuildComponentOutcome.IN_PROGRESS, name = "running")
            )
        )

        assertEquals(listOf("passes"), results.passed.map { it.testName })
        assertEquals(listOf("skipped"), results.skipped.map { it.testName })
        assertEquals(listOf("alwaysFails"), results.failed.map { it.testName })
        assertEquals(listOf("flaky"), results.flaky.map { it.testName })
        assertEquals(setOf("cancelled", "running"), results.cancelled.map { it.testName }.toSet())
        assertEquals(results.totalCount, results.passed.size + results.skipped.size + results.failed.size + results.flaky.size + results.cancelled.size)
        assertEquals(6, results.totalCount)
    }

    @Test
    fun `a test's failures are its last failed attempt's`() {
        val first = Failure(FailureId("first"), "first", null, emptyList(), emptyMap())
        val second = Failure(FailureId("second"), "second", null, emptyList(), emptyMap())
        val test = TestResult(
            listOf(
                attempt(BuildComponentOutcome.FAILED, 1, failures = listOf(first)),
                attempt(BuildComponentOutcome.FAILED, 2, failures = listOf(second)),
                attempt(BuildComponentOutcome.CANCELLED, 3)
            )
        )
        assertEquals(listOf(second), test.lastFailures)
    }
}
