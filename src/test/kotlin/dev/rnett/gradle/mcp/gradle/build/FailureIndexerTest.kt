package dev.rnett.gradle.mcp.gradle.build

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class FailureIndexerTest {

    private fun content(message: String) = FailureContent(message, null, emptySet(), emptyMap())

    @Test
    fun `failure IDs are short and random, and one failure keeps its ID`() {
        val indexer = FailureIndexer()

        val id = indexer.index(content("boom")).id
        assertTrue(Regex("f-[0-9a-z]{8}").matches(id), "Expected a short failure ID, but got $id")
        assertEquals(id, indexer.index(content("boom")).id)
        assertNotEquals(id, indexer.index(content("other")).id)
    }
}
