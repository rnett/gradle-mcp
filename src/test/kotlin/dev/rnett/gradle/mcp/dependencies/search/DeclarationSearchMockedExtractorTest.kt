package dev.rnett.gradle.mcp.dependencies.search

import dev.rnett.gradle.mcp.GradleMcpEnvironment
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.fixtures.dependencies.search.index
import dev.rnett.gradle.mcp.tools.PaginationInput
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Declaration indexing and search over a stand-in extractor, so no native parser is loaded. */
class DeclarationSearchMockedExtractorTest {

    @TempDir
    lateinit var tempDir: Path

    // Relaxed, so ensureLoaded succeeds unless a test says otherwise.
    private val extractor = mockk<TreeSitterDeclarationExtractor>(relaxed = true)
    private val search = DeclarationSearch(extractor)

    @BeforeEach
    fun stubExtractor() {
        // A file's content is the name of the one class it declares.
        coEvery { extractor.extractSymbols(any<String>(), any()) } answers {
            val name = firstArg<String>()
            if (name == UNPARSEABLE) throw IllegalArgumentException("unparseable")
            listOf(ExtractedSymbol(name = name, fqn = "p.$name", packageName = "p", line = 1, offset = 0))
        }
    }

    /** Seven files declaring Target; [keepFive] drops the last two, as the session view's existence check would. */
    private suspend fun indexSevenTargets(): Path {
        val indexDir = tempDir.resolve("index")
        val entries = (0 until 7).map { i -> IndexEntry("p/File$i.kt") { "Target" } }
        with(ProgressReporter.NONE) { search.index(entries.asSequence(), indexDir) }
        return indexDir
    }

    private val keepFive: (String) -> Boolean = { path -> !path.endsWith("File5.kt") && !path.endsWith("File6.kt") }

    @Test
    fun `filtered search has more when matches remain past the page`() = runTest {
        val response = search.search(listOf(indexSevenTargets()), "Target", PaginationInput(offset = 0, limit = 2), keepFive)

        assertEquals(2, response.results.size)
        assertTrue(response.hasMore)
    }

    @Test
    fun `filtered search has no more on a partial last page`() = runTest {
        val response = search.search(listOf(indexSevenTargets()), "Target", PaginationInput(offset = 4, limit = 2), keepFive)

        assertEquals(1, response.results.size)
        assertFalse(response.hasMore)
    }

    @Test
    fun `filtered search has no more when the page ends at the last filtered match`() = runTest {
        // Two filtered-out matches lie past this page, so counting unfiltered hits would wrongly report more.
        val response = search.search(listOf(indexSevenTargets()), "Target", PaginationInput(offset = 3, limit = 2), keepFive)

        assertEquals(2, response.results.size)
        assertFalse(response.hasMore)
    }

    @Test
    fun `filtered search at the maximum limit returns every match`() = runTest {
        val response = search.search(listOf(indexSevenTargets()), "Target", PaginationInput.ALL_LINES, keepFive)

        assertEquals(5, response.results.size)
        assertFalse(response.hasMore)
    }

    @Test
    fun `indexing fails as a whole and leaves no index when the parsers can't load`() = runTest {
        coEvery { extractor.ensureLoaded() } throws ParserUnavailableException(IllegalStateException("offline"))
        val casBaseDir = tempDir.resolve("cas")
        val indexService = DefaultIndexService(GradleMcpEnvironment(tempDir.resolve("mcp")), listOf(search))

        assertFailsWith<ParserUnavailableException> {
            with(ProgressReporter.NONE) { indexService.indexFiles(casBaseDir, flowOf(IndexEntry("p/Alpha.kt") { "Alpha" }), search) }
        }

        assertFalse(casBaseDir.resolve("index").resolve(search.markerFileName).exists(), "A completion marker would keep the empty index for good")
        assertFalse(casBaseDir.resolve("index").resolve(search.name).exists(), "The partial index must be removed")
    }

    @Test
    fun `a file that fails to parse is skipped and the index still completes`() = runTest {
        val casBaseDir = tempDir.resolve("cas")
        val indexService = DefaultIndexService(GradleMcpEnvironment(tempDir.resolve("mcp")), listOf(search))
        val files = flowOf(IndexEntry("p/Broken.kt") { UNPARSEABLE }, IndexEntry("p/Alpha.kt") { "Alpha" })

        with(ProgressReporter.NONE) { indexService.indexFiles(casBaseDir, files, search) }

        assertTrue(casBaseDir.resolve("index").resolve(search.markerFileName).exists())
        val found = search.search(listOf(casBaseDir.resolve("index").resolve(search.name)), "Alpha").results
        assertEquals(listOf("p/Alpha.kt"), found.map { it.relativePath })
    }

    private companion object {
        const val UNPARSEABLE = "unparseable source"
    }
}
