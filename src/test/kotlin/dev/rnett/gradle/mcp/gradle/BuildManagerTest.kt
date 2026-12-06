package dev.rnett.gradle.mcp.gradle

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BuildManagerTest {

    @Test
    fun `build IDs are short, random and distinct across managers`() {
        // Two managers stand in for two server processes: a counted ID would repeat across them.
        val ids = listOf(BuildManager(), BuildManager()).flatMap { manager ->
            manager.use { m -> List(300) { m.newId().id } }
        }

        val pattern = Regex("b-[0-9a-z]{8}")
        val malformed = ids.filterNot { pattern.matches(it) }
        assertTrue(malformed.isEmpty(), "IDs not matching $pattern: $malformed")
        assertEquals(ids.size, ids.toSet().size, "Duplicate IDs: ${ids.groupBy { it }.filterValues { it.size > 1 }.keys}")
    }
}
