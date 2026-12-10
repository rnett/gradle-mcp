package dev.rnett.gradle.mcp.tools.dependencies

import dev.rnett.gradle.mcp.DI
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.dependencies.GradleSourceService
import dev.rnett.gradle.mcp.dependencies.SourceIndexService
import dev.rnett.gradle.mcp.dependencies.SourcesService
import dev.rnett.gradle.mcp.dependencies.model.MergedSourcesDir
import dev.rnett.gradle.mcp.dependencies.model.ProjectManifest
import dev.rnett.gradle.mcp.dependencies.model.SessionViewSourcesDir
import dev.rnett.gradle.mcp.dependencies.model.SourcesDir
import dev.rnett.gradle.mcp.dependencies.search.DeclarationSearch
import dev.rnett.gradle.mcp.dependencies.search.FullTextSearch
import dev.rnett.gradle.mcp.dependencies.search.GlobSearch
import dev.rnett.gradle.mcp.dependencies.search.NestedPackageContents
import dev.rnett.gradle.mcp.dependencies.search.PackageContents
import dev.rnett.gradle.mcp.dependencies.search.SearchProvider
import dev.rnett.gradle.mcp.dependencies.search.SearchResponse
import dev.rnett.gradle.mcp.dependencies.search.SearchResult
import dev.rnett.gradle.mcp.dependencies.search.SubPackageContents
import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import dev.rnett.gradle.mcp.tools.ToolNames
import dev.rnett.gradle.mcp.tools.utf8Size
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.BeforeEach
import org.koin.core.module.Module
import org.koin.dsl.module
import org.junit.jupiter.api.Test
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DependencySourceToolsTest : BaseMcpServerTest() {

    private lateinit var sourcesService: SourcesService
    private lateinit var gradleSourceService: GradleSourceService
    private lateinit var indexService: SourceIndexService
    private lateinit var mockSources: SourcesDir

    override fun createTestModules(): List<Module> = listOf(
        super.createTestModule(),
        module {
            single<SearchProvider>(DI.SearchProviderQualifiers.DECLARATIONS) { mockk<DeclarationSearch>(relaxed = true) }
            single<SearchProvider>(DI.SearchProviderQualifiers.FULL_TEXT) { mockk<FullTextSearch>(relaxed = true) }
            single<SearchProvider>(DI.SearchProviderQualifiers.GLOB) { mockk<GlobSearch>(relaxed = true) }
        }
    )

    @BeforeEach
    fun setupTest() = runTest {
        sourcesService = server.koin.get()
        gradleSourceService = server.koin.get()
        indexService = server.koin.get()

        mockSources = mockk<SourcesDir>(relaxed = true)
        every { mockSources.sources } returns tempDir
        every { mockSources.lastRefresh() } returns null
        every { mockSources.resolveIndexDirs(any()) } returns emptyList()

        coEvery { with(any<ProgressReporter>()) { sourcesService.resolveAndProcessProjectSources(any(), any(), any(), any(), any(), any()) } } returns mockSources

    }

    private fun resultText(result: CallToolResult): String =
        (result.content.first() as TextContent).text!!

    // ─── read_dependency_sources ───────────────────────────────────────────────

    @Test
    fun `read_dependency_sources success path includes Sources root header`() = runTest {
        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("projectPath", ":")
            }
        ) as CallToolResult

        assertContains(resultText(result), "Sources root:")
        assertContains(resultText(result), "Sources have not been refreshed yet.")
    }

    @Test
    fun `read_dependency_sources invalid path error includes Sources root header`() = runTest {
        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("path", "../../etc/passwd")
                put("projectPath", ":")
            }
        ) as CallToolResult

        val text = resultText(result)
        assertContains(text, "Sources root:")
        assertContains(text, "Invalid path:")
    }

    @Test
    fun `read_dependency_sources path not found error includes Sources root header`() = runTest {
        coEvery { indexService.listPackageContents(any(), any()) } returns null

        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("path", "nonexistent/path/file.kt")
                put("projectPath", ":")
            }
        ) as CallToolResult

        val text = resultText(result)
        assertContains(text, "Sources root:")
        assertContains(text, "Path not found:")
    }

    @Test
    fun `read_dependency_sources reports empty filtered scope note for genuinely empty session view`() = runTest {
        coEvery { with(any<ProgressReporter>()) { sourcesService.resolveAndProcessProjectSources(any(), any(), any(), any(), any(), any()) } } returns sessionView(
            name = "empty-session",
            failedDependencies = emptyList()
        )

        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("projectPath", ":")
                put("dependency", "^org\\.example:missing(:.*)?$")
            }
        ) as CallToolResult

        assertContains(resultText(result), "selected scope contains no dependency sources")
    }

    @Test
    fun `read_dependency_sources does not report empty filtered scope note for failed session view`() = runTest {
        coEvery { with(any<ProgressReporter>()) { sourcesService.resolveAndProcessProjectSources(any(), any(), any(), any(), any(), any()) } } returns sessionView(
            name = "failed-session",
            failedDependencies = listOf("org.example:broken:1.0")
        )

        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("projectPath", ":")
                put("dependency", "^org\\.example:broken(:.*)?$")
            }
        ) as CallToolResult

        assertFalse(resultText(result).contains("selected scope contains no dependency sources"))
    }

    @Test
    fun `read_dependency_sources surfaces no-source diagnostic as tool error`() = runTest {
        coEvery { with(any<ProgressReporter>()) { sourcesService.resolveAndProcessProjectSources(any(), any(), any(), any(), any(), any()) } } throws IllegalArgumentException(
            "Dependency filter '^org\\.example:no-sources(:.*)?$' matched dependencies in project ':', but none have sources."
        )

        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("projectPath", ":")
                put("dependency", "^org\\.example:no-sources(:.*)?$")
            }
        ) as CallToolResult

        assertTrue(result.isError == true)
        assertContains(resultText(result), "matched dependencies")
        assertContains(resultText(result), "none have sources")
    }

    // ─── search_dependency_sources ─────────────────────────────────────────────

    @Test
    fun `search_dependency_sources success path includes Sources root header`() = runTest {
        coEvery { indexService.search(any(), any(), any(), any()) } returns SearchResponse<SearchResult>(
            results = emptyList()
        )

        val result = server.client.callTool(
            ToolNames.SEARCH_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("query", "SomeClass")
                put("projectPath", ":")
            }
        ) as CallToolResult

        assertContains(resultText(result), "Sources root:")
    }

    @Test
    fun `search_dependency_sources error path includes Sources root header`() = runTest {
        coEvery { indexService.search(any(), any(), any(), any()) } returns SearchResponse<SearchResult>(
            results = emptyList(),
            error = "Index not found — use fresh=true"
        )

        val result = server.client.callTool(
            ToolNames.SEARCH_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("query", "SomeClass")
                put("projectPath", ":")
            }
        ) as CallToolResult

        val text = resultText(result)
        assertContains(text, "Sources root:")
        assertContains(text, "Index not found")
        assertTrue(result.isError == true)
    }

    @Test
    fun `search_dependency_sources does not include redundant sources root in plain error text`() = runTest {
        coEvery { indexService.search(any(), any(), any(), any()) } returns SearchResponse<SearchResult>(
            results = emptyList()
        )

        val result = server.client.callTool(
            ToolNames.SEARCH_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("query", "SomeClass")
                put("projectPath", ":")
            }
        ) as CallToolResult

        // Should not expose internal error branch (dead code removed)
        assertFalse(result.isError == true)
    }

    // ─── walkDirectory: depth-limit annotations ────────────────────────────────

    @Test
    fun `walkDirectory annotates directories at the depth limit with item count`() = runTest {
        // Create: tempDir/level1/level2/ with 3 children
        val level1 = tempDir.resolve("level1").createDirectories()
        val level2 = level1.resolve("level2").createDirectories()
        level2.resolve("a.kt").createFile()
        level2.resolve("b.kt").createFile()
        level2.resolve("c.kt").createFile()

        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("projectPath", ":")
            }
        ) as CallToolResult

        val text = resultText(result)
        // level2 is at depth 2 (the limit for maxDepth=2), so it should get "(3 items)"
        assertContains(text, "(3 items)")
    }

    @Test
    fun `walkDirectory does NOT annotate directories within the depth limit`() = runTest {
        // Create: tempDir/level1/ with one child file
        val level1 = tempDir.resolve("level1").createDirectories()
        level1.resolve("file.kt").createFile()

        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("projectPath", ":")
            }
        ) as CallToolResult

        val text = resultText(result)
        // level1 is at depth 1 (within limit), its children will be walked — no count suffix
        assertFalse(text.contains("level1/  ("))
    }

    @Test
    fun `walkDirectory annotates empty directory at depth limit with 0 items`() = runTest {
        val level1 = tempDir.resolve("level1").createDirectories()
        level1.resolve("emptyDir").createDirectories()

        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("projectPath", ":")
            }
        ) as CallToolResult

        assertContains(resultText(result), "(0 items)")
    }

    // ─── nested package listing ────────────────────────────────────────────────

    @Test
    fun `nested package listing shows sub-packages with their symbol count`() = runTest {
        coEvery { indexService.listPackageContents(any(), any()) } returns PackageContents(
            symbols = emptyList(),
            subPackages = listOf("collections", "coroutines")
        )
        coEvery { indexService.listNestedPackageContents(any(), any()) } returns NestedPackageContents(
            symbols = emptyList(),
            subPackages = listOf(
                SubPackageContents(name = "collections", symbols = listOf("List", "Map", "Set"), subPackages = emptyList()),
                SubPackageContents(name = "coroutines", symbols = listOf("launch", "async"), subPackages = emptyList())
            )
        )

        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("path", "kotlin.stdlib")
                put("projectPath", ":")
            }
        ) as CallToolResult

        val text = resultText(result)
        assertContains(text, "collections/  (3 symbols)")
        assertContains(text, "coroutines/  (2 symbols)")
    }

    @Test
    fun `nested package listing shows sub-package count for entries with no direct symbols`() = runTest {
        coEvery { indexService.listPackageContents(any(), any()) } returns PackageContents(
            symbols = emptyList(),
            subPackages = listOf("io")
        )
        coEvery { indexService.listNestedPackageContents(any(), any()) } returns NestedPackageContents(
            symbols = emptyList(),
            subPackages = listOf(
                SubPackageContents(name = "io", symbols = emptyList(), subPackages = listOf("ktor", "okhttp"))
            )
        )

        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("path", "kotlin.stdlib")
                put("projectPath", ":")
            }
        ) as CallToolResult

        assertContains(resultText(result), "io/  (2 sub-packages)")
    }

    @Test
    fun `nested package listing with too many sub-packages shows flat list with note`() = runTest {
        val manySubPackages = (1..31).map { "pkg$it" }
        coEvery { indexService.listPackageContents(any(), any()) } returns PackageContents(
            symbols = emptyList(),
            subPackages = manySubPackages
        )
        coEvery { indexService.listNestedPackageContents(any(), any()) } returns NestedPackageContents(
            symbols = emptyList(),
            subPackages = manySubPackages.map { SubPackageContents(name = it, symbols = emptyList(), subPackages = emptyList()) },
            tooManySubPackages = true
        )

        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("path", "kotlin.stdlib")
                put("projectPath", ":")
            }
        ) as CallToolResult

        assertContains(resultText(result), "too many sub-packages to expand")
    }

    // ─── JDK source auto-inclusion ────────────────────────────────────────────

    @Test
    fun `read_dependency_sources can read JDK sources from reserved session-view path`() = runTest {
        val jdkFile = tempDir.resolve("jdk/sources/java.base/java/lang/String.java")
        jdkFile.parent.createDirectories()
        jdkFile.writeText("package java.lang;\npublic class String {}")

        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("path", "jdk/sources/java.base/java/lang/String.java")
                put("projectPath", ":")
            }
        ) as CallToolResult

        val text = resultText(result)
        assertContains(text, "package java.lang;")
    }

    // ─── file paging ──────────────────────────────────────────────────────────

    private fun numberedLines(count: Int): String =
        (1..count).joinToString("\n") { "line $it ".padEnd(40, 'x') }

    private suspend fun readFile(path: String, offset: Int? = null, limit: Int? = null): String {
        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("path", path)
                put("projectPath", ":")
                if (offset != null || limit != null) {
                    put("pagination", buildJsonObject {
                        if (offset != null) put("offset", offset)
                        if (limit != null) put("limit", limit)
                    })
                }
            }
        ) as CallToolResult
        return resultText(result)
    }

    @Test
    fun `a short file comes back whole with no footer`() = runTest {
        val file = tempDir.resolve("lib/Short.kt")
        file.parent.createDirectories()
        file.writeText(numberedLines(150))

        val text = readFile("lib/Short.kt")

        assertContains(text, "line 1 ")
        assertContains(text, "line 150 ")
        assertFalse(text.contains("Pagination:"), "A file under the budget should have no footer:\n$text")
    }

    @Test
    fun `a file over the budget is cut at a line boundary with the fence before the footer`() = runTest {
        val file = tempDir.resolve("lib/Long.kt")
        file.parent.createDirectories()
        val content = numberedLines(2000)
        file.writeText(content)

        val text = readFile("lib/Long.kt")

        assertTrue(text.utf8Size() < 10_000, "The result should stay under 10,000 bytes, was ${text.utf8Size()}")
        val window = text.substringAfter("File: lib/Long.kt\n```\n").substringBefore("\n```")
        val shown = window.lines()
        assertTrue(shown.size < 2000)
        assertEquals(content.lines().take(shown.size), shown, "Window should be whole lines from the start")

        val footer = text.substringAfter("$window\n```")
        assertContains(footer, "Pagination: Showing lines 1 to ${shown.size} of 2000.")
        assertContains(footer, "`offset=${shown.size}`, `limit=${shown.size}`")
    }

    @Test
    fun `offset and limit return exactly those lines`() = runTest {
        val file = tempDir.resolve("lib/Long.kt")
        file.parent.createDirectories()
        val content = numberedLines(2000)
        file.writeText(content)

        val text = readFile("lib/Long.kt", offset = 1200, limit = 60)

        val window = text.substringAfter("File: lib/Long.kt\n```\n").substringBefore("\n```")
        assertEquals(content.lines().subList(1200, 1260), window.lines())
        assertContains(text, "Pagination: Showing lines 1201 to 1260 of 2000.")
        assertContains(text, "`offset=1260`, `limit=60`")
    }

    @Test
    fun `plain read resolves sources without requesting declaration indexing`() = runTest {
        val jdkFile = tempDir.resolve("jdk/sources/java.base/java/lang/String.java")
        jdkFile.parent.createDirectories()
        jdkFile.writeText("package java.lang; public class String {}")

        server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("path", "jdk/sources/java.base/java/lang/String.java")
                put("projectPath", ":")
            }
        )

        coVerify {
            with(any<ProgressReporter>()) {
                sourcesService.resolveAndProcessProjectSources(any(), any(), any(), any(), any(), null)
            }
        }
        coVerify(exactly = 0) {
            with(any<ProgressReporter>()) { sourcesService.ensureProviderIndexed(any(), any()) }
        }
    }

    @Test
    fun `package read indexes dependency session view on demand`() = runTest {
        coEvery { indexService.listPackageContents(any(), "java.lang") } returns PackageContents(
            symbols = listOf("String"),
            subPackages = emptyList()
        )
        coEvery { indexService.listNestedPackageContents(any(), "java.lang") } returns null

        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("path", "java.lang")
                put("projectPath", ":")
            }
        ) as CallToolResult

        assertContains(resultText(result), "String")
        coVerify(exactly = 1) {
            with(any<ProgressReporter>()) { sourcesService.ensureProviderIndexed(mockSources, any()) }
        }
    }

    @Test
    fun `gradle package read indexes resolved Gradle sources on demand`() = runTest {
        val storage = tempDir.resolve("gradle-sources/9.0").createDirectories()
        val gradleSources = MergedSourcesDir(
            storagePath = storage,
            sourcesPath = storage.resolve("sources").createDirectories(),
            metadataPath = storage.resolve("metadata").createDirectories()
        )
        coEvery {
            with(any<ProgressReporter>()) { gradleSourceService.getGradleSources(any(), any(), any(), any()) }
        } returns gradleSources
        coEvery { indexService.listPackageContents(gradleSources, "org.gradle.api") } returns PackageContents(
            symbols = listOf("Project"),
            subPackages = emptyList()
        )
        coEvery { indexService.listNestedPackageContents(gradleSources, "org.gradle.api") } returns null

        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("gradleOwnSource", true)
                put("path", "org.gradle.api")
            }
        ) as CallToolResult

        assertContains(resultText(result), "Project")
        coVerify(exactly = 1) {
            with(any<ProgressReporter>()) { gradleSourceService.ensureIndexed(gradleSources, any()) }
        }
    }

    @Test
    fun `search includes JDK sources in unified index`() = runTest {
        coEvery { indexService.search(any(), any(), any(), any()) } returns SearchResponse<SearchResult>(
            results = listOf(
                SearchResult(
                    relativePath = "com/example/DepClass.kt",
                    file = tempDir.resolve("com/example/DepClass.kt"),
                    line = 1,
                    snippet = "class DepClass",
                    score = 1.0f,
                    matchLines = listOf(1)
                ),
                SearchResult(
                    relativePath = "jdk/sources/java.base/java/util/List.java",
                    file = tempDir.resolve("jdk/sources/java.base/java/util/List.java"),
                    line = 1,
                    snippet = "public interface List",
                    score = 1.0f,
                    matchLines = listOf(1)
                )
            )
        )

        val result = server.client.callTool(
            ToolNames.SEARCH_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("query", "List")
                put("projectPath", ":")
            }
        ) as CallToolResult

        val text = resultText(result)
        assertContains(text, "DepClass")
        assertContains(text, "List")
    }

    @Test
    fun `search still requests its selected provider during resolution`() = runTest {
        coEvery { indexService.search(any(), any(), any(), any()) } returns SearchResponse(results = emptyList())

        server.client.callTool(
            ToolNames.SEARCH_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("query", "String")
                put("searchType", "DECLARATION")
                put("projectPath", ":")
            }
        )

        coVerify {
            with(any<ProgressReporter>()) {
                sourcesService.resolveAndProcessProjectSources(any(), any(), any(), any(), any(), match { it != null })
            }
        }
    }

    @Test
    fun `gradle own source skips dependency source resolution`() = runTest {
        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("gradleOwnSource", true)
            }
        ) as CallToolResult

        val text = resultText(result)
        assertContains(text, "Sources root:")
        coVerify(exactly = 0) {
            with(any<ProgressReporter>()) { sourcesService.resolveAndProcessProjectSources(any(), any(), any(), any(), any(), any()) }
        }
    }

    @Test
    fun `JDK sources missing gracefully skips`() = runTest {
        val result = server.client.callTool(
            ToolNames.READ_DEPENDENCY_SOURCES, buildJsonObject {
                put("projectRoot", tempDir.toString())
                put("projectPath", ":")
            }
        ) as CallToolResult

        val text = resultText(result)
        assertContains(text, "Sources root:")
    }

    private fun sessionView(name: String, failedDependencies: List<String>): SessionViewSourcesDir {
        val baseDir = tempDir.resolve(name).createDirectories()
        return SessionViewSourcesDir(
            sessionId = name,
            baseDir = baseDir,
            sources = baseDir.resolve("sources").createDirectories(),
            manifest = ProjectManifest(name, "now", emptyList(), failedDependencies = failedDependencies),
            casBaseDir = tempDir.resolve("cas")
        )
    }
}
