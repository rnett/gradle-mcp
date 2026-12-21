package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.gradle.BuildId
import dev.rnett.gradle.mcp.gradle.BuildManager
import dev.rnett.gradle.mcp.gradle.GradleInvocationArguments
import dev.rnett.gradle.mcp.gradle.build.BuildComponentOutcome
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import dev.rnett.gradle.mcp.gradle.build.FinishedBuild
import dev.rnett.gradle.mcp.gradle.build.PhaseCount
import dev.rnett.gradle.mcp.gradle.build.TaskResult
import dev.rnett.gradle.mcp.gradle.build.TestAttempt
import dev.rnett.gradle.mcp.gradle.build.TestResults
import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class OldGradleNotesTest {

    private val tools = GradleBuildLookupTools(mockk<BuildManager>(relaxed = true))

    private val problemsNote = "doesn't report problems this server can read; Gradle 8.6 is the first that does."
    private val phasesNote = "doesn't report build phases; Gradle 7.6 is the first that does."
    private val testOutputNote = "doesn't report a test's own output; Gradle 6.0 is the first that does."
    private val originsNote = "doesn't report which plugin registered a task; Gradle 5.1 is the first that does."

    /** A build as old Gradle leaves it: no problems, zero phase counts, no task origin and an empty test output. */
    private fun build(gradleVersion: String?): FinishedBuild = FinishedBuild(
        id = BuildId("fixed-build-id"),
        args = GradleInvocationArguments.DEFAULT,
        startTime = Instant.fromEpochMilliseconds(0),
        consoleOutput = "BUILD SUCCESSFUL",
        publishedScans = emptyList(),
        testResults = TestResults(
            listOf(
                TestAttempt("works", "com.example.ATest", "", 1.seconds, null, BuildComponentOutcome.SUCCESS, emptyMap(), emptyList(), ":test")
            )
        ),
        problemAggregations = emptyMap(),
        taskResults = mapOf(":compile" to TaskResult(":compile", BuildComponentOutcome.SUCCESS, 1.seconds, null, null)),
        outcome = BuildOutcome.Success,
        finishTime = Instant.fromEpochMilliseconds(1000),
        phaseCounts = mapOf(
            "configuration" to PhaseCount(0, 0),
            "dependency-resolution" to PhaseCount(0, 0),
            "task-execution" to PhaseCount(0, 0)
        ),
        taskOriginAggregation = mapOf("_unknown" to 1),
        gradleVersion = gradleVersion
    )

    private fun args(kind: GradleBuildLookupTools.QueryKind, query: String? = null) =
        GradleBuildLookupTools.QueryBuildArgs(buildId = BuildId("fixed-build-id"), kind = kind, query = query)

    /** Every view a note can change, joined, so one check covers them all. */
    private fun allViews(gradleVersion: String?): String {
        val build = build(gradleVersion)
        return listOf(
            build.toOutputString(),
            tools.getProblemsOutput(build, args(GradleBuildLookupTools.QueryKind.PROBLEMS)),
            tools.getTasksOutput(build, args(GradleBuildLookupTools.QueryKind.TASKS)),
            tools.getTestsOutput(build, args(GradleBuildLookupTools.QueryKind.TESTS, "com.example.ATest.works")),
        ).joinToString("\n=====\n")
    }

    private fun assertNotes(output: String, vararg present: String) {
        listOf(problemsNote, phasesNote, testOutputNote, originsNote).forEach { note ->
            if (note in present) assertContains(output, note) else assertFalse(output.contains(note), "Unexpected note: $note\n$output")
        }
    }

    @Test
    fun `Gradle 8_5 says it reports no readable problems, in the summary and the problems view`() {
        val build = build("8.5")
        assertContains(build.toOutputString(), "Problems:     Gradle 8.5 $problemsNote Read the failures and console instead.")
        assertContains(
            tools.getProblemsOutput(build, args(GradleBuildLookupTools.QueryKind.PROBLEMS)),
            "Gradle 8.5 $problemsNote Read the failures and console instead."
        )
        assertFalse(tools.getProblemsOutput(build, args(GradleBuildLookupTools.QueryKind.PROBLEMS)).contains("Severity | Id"))
        assertFalse(build.toOutputString().contains("Problems:     0"))
        assertNotes(allViews("8.5"), problemsNote)
    }

    @Test
    fun `Gradle 7_5 also says it reports no build phases, in place of the counts`() {
        val summary = build("7.5").toOutputString()
        assertContains(summary, "Work:\n  Gradle 7.5 $phasesNote\n")
        assertFalse(summary.contains("configuration: 0 completed"))
        assertNotes(allViews("7.5"), problemsNote, phasesNote)
    }

    @Test
    fun `Gradle 5_0 also says it reports no test output and no task origin`() {
        val build = build("5.0")
        val test = tools.getTestsOutput(build, args(GradleBuildLookupTools.QueryKind.TESTS, "com.example.ATest.works"))
        assertContains(test, "Test console output: Gradle 5.0 $testOutputNote The task's output or the console has it.")

        val tasks = tools.getTasksOutput(build, args(GradleBuildLookupTools.QueryKind.TASKS))
        assertContains(tasks, "Task Origins: Gradle 5.0 $originsNote")
        assertFalse(tasks.contains("_unknown"))

        assertNotes(allViews("5.0"), problemsNote, phasesNote, testOutputNote, originsNote)
    }

    @Test
    fun `a release candidate counts as its release`() {
        assertNotes(allViews("8.6-rc-1"))
        assertNotes(allViews("7.6-milestone-2"), problemsNote)
    }

    @Test
    fun `a current Gradle or an unknown version leaves every view as it was`() {
        val unknown = allViews(null)
        assertNotes(unknown)
        assertEquals(unknown, allViews("9.9.3"))
        assertContains(unknown, "Problems:     0")
        assertContains(unknown, "configuration: 0 completed")
        assertContains(unknown, "_unknown: 1")
        assertContains(unknown, "Test console output:\n")
    }
}
