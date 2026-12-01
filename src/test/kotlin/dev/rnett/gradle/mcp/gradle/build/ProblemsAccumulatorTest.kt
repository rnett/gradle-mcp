package dev.rnett.gradle.mcp.gradle.build

import io.mockk.every
import io.mockk.mockk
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
}
