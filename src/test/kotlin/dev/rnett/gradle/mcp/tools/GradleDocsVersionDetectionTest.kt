package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.GradleVersionService
import dev.rnett.gradle.mcp.LatestStableGradleVersion
import dev.rnett.gradle.mcp.LatestStableGradleVersion.Source
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.dependencies.gradle.docs.DocsPageContent
import dev.rnett.gradle.mcp.dependencies.gradle.docs.DocsSearchResponse
import dev.rnett.gradle.mcp.dependencies.gradle.docs.DocsSearchResult
import dev.rnett.gradle.mcp.dependencies.gradle.docs.DocsSectionSummary
import dev.rnett.gradle.mcp.dependencies.gradle.docs.GradleDocsService
import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import dev.rnett.gradle.mcp.isLatestStableAlias
import io.mockk.coEvery
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import org.koin.core.module.Module
import org.koin.dsl.module
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals

/** The version line every text result opens with, one test per way the version can be chosen. */
class GradleDocsVersionDetectionTest : BaseMcpServerTest() {

    private class FakeGradleVersionService : GradleVersionService {
        var latest = LatestStableGradleVersion("9.9.4", Source.FETCHED_LIVE)

        override suspend fun resolveVersion(version: String?): String =
            if (version == null || isLatestStableAlias(version)) latest.version else version

        override suspend fun resolveLatestStable(): LatestStableGradleVersion = latest
    }

    private val versionService = FakeGradleVersionService()
    val mockDocsService: GradleDocsService get() = server.koin.get()

    override fun createTestModules(): List<Module> = listOf(
        super.createTestModule(),
        module { single<GradleVersionService> { versionService } }
    )

    private fun project(name: String, distributionUrl: String?): Path {
        val root = tempDir.resolve(name).createDirectories()
        if (distributionUrl != null) {
            root.resolve("gradle/wrapper").createDirectories().resolve("gradle-wrapper.properties").writeText("distributionUrl=$distributionUrl")
        }
        return root
    }

    /** The first line of a page read, a search and the section list made with [args], which must all agree. */
    private suspend fun versionLine(args: JsonObjectBuilder.() -> Unit): String {
        coEvery { with(any<ProgressReporter>()) { mockDocsService.getDocsPageContent(any(), any()) } } returns DocsPageContent.Markdown("# Page")
        coEvery { with(any<ProgressReporter>()) { mockDocsService.searchDocs(any(), any(), any()) } } returns
                DocsSearchResponse(listOf(DocsSearchResult("Title", "userguide/page.md", "snippet", "userguide")))
        coEvery { with(any<ProgressReporter>()) { mockDocsService.summarizeSections(any()) } } returns listOf(DocsSectionSummary("userguide", "User Guide", 1))

        suspend fun firstLine(extra: JsonObjectBuilder.() -> Unit): String {
            val result = server.client.callTool(ToolNames.GRADLE_DOCS, buildJsonObject { args(); extra() }) as CallToolResult
            return (result.content.first() as TextContent).text.lines().first()
        }

        val lines = listOf(
            firstLine { put("path", "userguide/page.md") },
            firstLine { put("query", "page") },
            firstLine { },
        )
        assertEquals(1, lines.distinct().size, "Every result should open with the same line: $lines")
        return lines.first()
    }

    @Test
    fun `a concrete version is named alone`() = runTest {
        assertEquals("Gradle 8.14 docs.", versionLine { put("version", "8.14") })
    }

    @Test
    fun `latest or current is named as the latest stable release`() = runTest {
        assertEquals("Gradle 9.9.4 docs (the latest stable release).", versionLine { put("version", "latest") })
        assertEquals("Gradle 9.9.4 docs (the latest stable release).", versionLine { put("version", "current") })
    }

    @Test
    fun `the wrapper version is named as the project's`() = runTest {
        val root = project("wrapper", "https\\://services.gradle.org/distributions/gradle-8.5-bin.zip")
        assertEquals("Gradle 8.5 docs (the project's wrapper version).", versionLine { put("projectRoot", root.toString()) })
    }

    @Test
    fun `a release candidate or milestone wrapper is named as the project's`() = runTest {
        val rc = project("rc", "https\\://services.gradle.org/distributions/gradle-9.10.0-rc-1-bin.zip")
        assertEquals("Gradle 9.10.0-rc-1 docs (the project's wrapper version).", versionLine { put("projectRoot", rc.toString()) })
        val milestone = project("milestone", "https\\://services.gradle.org/distributions/gradle-8.0-milestone-6-all.zip")
        assertEquals("Gradle 8.0-milestone-6 docs (the project's wrapper version).", versionLine { put("projectRoot", milestone.toString()) })
    }

    @Test
    fun `no project falls back to latest stable and says so`() = runTest {
        assertEquals("Gradle 9.9.4 docs (the latest stable release, because no project was given).", versionLine { })
    }

    @Test
    fun `a wrapper naming no release falls back to latest stable and says so`() = runTest {
        val expected = "Gradle 9.9.4 docs (the latest stable release, because the project's wrapper doesn't name a Gradle release)."
        assertEquals(expected, versionLine { put("projectRoot", project("none", null).toString()) })
        val nightly = project("nightly", "https\\://services.gradle.org/distributions-snapshots/gradle-9.10-20261201000000+0000-bin.zip")
        assertEquals(expected, versionLine { put("projectRoot", nightly.toString()) })
    }

    @Test
    fun `the bundled stand-in for latest stable says so`() = runTest {
        versionService.latest = LatestStableGradleVersion("9.4.0", Source.BUNDLED_FALLBACK)
        val expected = "Gradle 9.4.0 docs (this server's own Gradle version, standing in because the latest release couldn't be looked up)."
        assertEquals(expected, versionLine { })
        assertEquals(expected, versionLine { put("version", "latest") })
        assertEquals(expected, versionLine { put("projectRoot", project("none", null).toString()) })
    }
}
