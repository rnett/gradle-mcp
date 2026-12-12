package dev.rnett.gradle.mcp.gradle.build

import dev.rnett.gradle.mcp.gradle.ProblemAggregation
import dev.rnett.gradle.mcp.gradle.ProblemSeverity
import io.github.smiley4.schemakenerator.core.annotations.Description
import kotlinx.serialization.Serializable
import java.nio.file.Path
import kotlin.time.Duration

data class TaskResult(
    val path: String,
    val outcome: BuildComponentOutcome,
    val duration: Duration,
    val consoleOutput: String?,
    val provenance: String? = null,

    /**
     * The verbatim Gradle [org.gradle.tooling.events.task.TaskSkippedResult.skipMessage] when the
     * outcome is SKIPPED or NO_SOURCE, otherwise null. Null for SUCCESS/FAILED/CANCELLED/
     * FROM_CACHE/UP_TO_DATE where the outcome enum is sufficient to describe the result.
     */
    val reason: String? = null
)

data class PhaseCount(
    val totalItems: Long,
    val completedItems: Long
)

/**
 * A build's tests, grouped from their attempts: attempts with the same task, suite and test name are one test.
 * The buckets partition [tests] by their derived [TestResult.status].
 */
class TestResults(attempts: Collection<TestAttempt>) {
    val tests: List<TestResult> = attempts
        .groupBy { Triple(it.taskPath, it.suiteName, it.testName) }
        .values
        .map { TestResult(it.sortedBy(TestAttempt::attempt)) }

    val passed: List<TestResult> = tests.filter { it.status == BuildComponentOutcome.SUCCESS }
    val skipped: List<TestResult> = tests.filter { it.status == BuildComponentOutcome.SKIPPED }
    val failed: List<TestResult> = tests.filter { it.status == BuildComponentOutcome.FAILED }
    val flaky: List<TestResult> = tests.filter { it.status == BuildComponentOutcome.FLAKY }

    /** Cancelled tests, and in a running build the tests still running. */
    val cancelled: List<TestResult> = tests.filter { it.status == BuildComponentOutcome.CANCELLED || it.status == BuildComponentOutcome.IN_PROGRESS }

    val totalCount: Int get() = tests.size
    val isEmpty: Boolean get() = tests.isEmpty()

    companion object {
        val EMPTY = TestResults(emptyList())
    }
}

/** One test, with its attempts in the order they ran; a test the build didn't retry has one. */
class TestResult(val attempts: List<TestAttempt>) {
    val testName: String get() = attempts.first().testName
    val suiteName: String? get() = attempts.first().suiteName
    val taskPath: String? get() = attempts.first().taskPath
    val fullName: String get() = attempts.first().fullName
    val last: TestAttempt get() = attempts.last()

    /** FLAKY when some attempt failed and some succeeded, in either order; otherwise FAILED if any failed; otherwise the last attempt's outcome. */
    val status: BuildComponentOutcome = run {
        val anyFailed = attempts.any { it.status == BuildComponentOutcome.FAILED }
        val anySucceeded = attempts.any { it.status == BuildComponentOutcome.SUCCESS }
        when {
            anyFailed && anySucceeded -> BuildComponentOutcome.FLAKY
            anyFailed -> BuildComponentOutcome.FAILED
            else -> last.status
        }
    }

    val executionDuration: Duration get() = attempts.fold(Duration.ZERO) { total, attempt -> total + attempt.executionDuration }

    /** The failures of the last attempt that failed, or none. */
    val lastFailures: List<Failure> get() = attempts.lastOrNull { it.status == BuildComponentOutcome.FAILED }?.failures.orEmpty()
}

/** One run of a test, with Gradle's own outcome for it. [attempt] counts from 1 among the runs of one test. */
data class TestAttempt(
    val testName: String,
    val suiteName: String?,
    val consoleOutput: String?,
    val executionDuration: Duration,
    val failures: List<Failure>?,
    val status: BuildComponentOutcome,
    val metadata: Map<String, String>,
    val attachments: List<Attachment>,
    val taskPath: String? = null,
    val attempt: Int = 1
) {
    val fullName: String get() = if (suiteName != null) "$suiteName.$testName" else testName
    data class Attachment(val path: Path, val mediaType: String?)
}

data class Failure(
    val id: FailureId,
    val message: String?,
    val description: String?,
    val causes: List<Failure>,
    val problemAggregations: Map<ProblemSeverity, List<ProblemAggregation>>
) {
    val problems: List<ProblemAggregation> get() = problemAggregations.values.flatten()
    fun flatten(): Sequence<Failure> = sequence {
        yield(this@Failure)
        yieldAll(causes.asSequence().flatMap { it.flatten() })
    }

    fun writeFailureTree(sb: StringBuilder, prefix: String = "") {
        sb.appendLine(prefix + "${id.id} - ${message ?: "No message"}")
        description?.prependIndent("$prefix  ")?.let { sb.appendLine(it) }

        if (problems.isNotEmpty()) {
            sb.appendLine("$prefix  Problems:")
            problems.forEach { sb.appendLine("$prefix    ${it.definition.id.id}") }
        }

        if (causes.isNotEmpty()) {
            sb.appendLine("$prefix  Causes:")
            causes.forEach { it.writeFailureTree(sb, "$prefix    ") }
        }
    }
}

@Serializable
@JvmInline
@Description("The ID of a Gradle failure, used to identify the failure when looking up more information.")
value class FailureId(val id: String)

data class GradleBuildScan(
    val url: String,
    val id: String,
    val develocityInstance: String
) {
    companion object {
        fun fromUrl(url: String): GradleBuildScan {
            val fixed = url.replace("https://gradle.com/s/", "https://scans.gradle.com/s/")
            return GradleBuildScan(fixed, fixed.substringAfter("/s/"), fixed.substringBefore("/s/"))
        }
    }
}

enum class BuildComponentOutcome {
    SUCCESS, FAILED, SKIPPED, UP_TO_DATE, FROM_CACHE, NO_SOURCE, CANCELLED, IN_PROGRESS,

    /** A test whose attempts include a failure and a success. Tests only, and never an attempt's outcome. */
    FLAKY
}