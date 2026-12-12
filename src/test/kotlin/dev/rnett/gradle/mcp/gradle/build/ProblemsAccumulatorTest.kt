package dev.rnett.gradle.mcp.gradle.build

import io.mockk.every
import io.mockk.mockk
import org.gradle.tooling.events.problems.Problem
import org.gradle.tooling.events.problems.ProblemAggregation
import org.gradle.tooling.events.problems.ProblemGroup
import org.gradle.tooling.events.problems.ProblemId
import org.gradle.tooling.events.problems.TaskPathLocation
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

@Suppress("UnstableApiUsage")
class ProblemsAccumulatorTest {

    @Test
    fun `task location names the task path`() {
        val location = mockk<TaskPathLocation> {
            every { buildTreePath } returns ":app:compileJava"
        }

        val descriptor = with(ProblemsAccumulator()) { location.toDescriptorString() }

        assertEquals("Task: :app:compileJava", descriptor)
    }

    // A strict mock: reading the deprecated getDisplayName(), which Gradle 10 removes, fails the test.
    private fun problemId(): ProblemId {
        val group = mockk<ProblemGroup> {
            every { name } returns "compilation"
            every { parent } returns null
        }
        return mockk<ProblemId> {
            every { name } returns "Unused variable"
            every { this@mockk.group } returns group
        }
    }

    @Test
    fun `a single problem is named by its id's name`() {
        val id = problemId()
        val problem = mockk<Problem>(relaxed = true) {
            every { definition.id } returns id
        }

        val accumulator = ProblemsAccumulator()
        accumulator.add(problem)

        assertEquals("Unused variable", accumulator.aggregate().single().definition.displayName)
    }

    @Test
    fun `an aggregated problem is named by its id's name`() {
        val id = problemId()
        val aggregation = mockk<ProblemAggregation>(relaxed = true) {
            every { definition.id } returns id
        }

        val accumulator = ProblemsAccumulator()
        accumulator.add(aggregation)

        assertEquals("Unused variable", accumulator.aggregate().single().definition.displayName)
    }
}
