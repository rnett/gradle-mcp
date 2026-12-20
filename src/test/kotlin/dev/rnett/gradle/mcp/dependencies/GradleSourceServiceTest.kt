package dev.rnett.gradle.mcp.dependencies

import dev.rnett.gradle.mcp.GradleMcpEnvironment
import dev.rnett.gradle.mcp.GradleVersionService
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.dependencies.model.MergedSourcesDir
import dev.rnett.gradle.mcp.dependencies.search.Index
import dev.rnett.gradle.mcp.dependencies.search.IndexService
import dev.rnett.gradle.mcp.dependencies.search.SearchProvider
import dev.rnett.gradle.mcp.dependencies.search.markerFileName
import dev.rnett.gradle.mcp.gradle.GradleProjectRoot
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.createParentDirectories
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GradleSourceServiceTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `resolved Gradle sources index on demand once under concurrent callers`() = runTest {
        val environment = GradleMcpEnvironment(tempDir.resolve("working"))
        val storageService = DefaultSourceStorageService(environment)
        val indexService = mockk<IndexService>(relaxed = true)
        val provider = mockk<SearchProvider>(relaxed = true)
        every { provider.name } returns "declarations"
        every { provider.indexVersion } returns 1
        coEvery {
            with(any<ProgressReporter>()) { indexService.indexFiles(any(), any(), provider) }
        } answers {
            val indexBaseDir = invocation.args[1] as Path
            indexBaseDir.resolve("index").resolve(provider.name).createDirectories()
            indexBaseDir.resolve("index").resolve(provider.markerFileName).createParentDirectories().createFile()
            Index(indexBaseDir.resolve("index"))
        }
        val service = DefaultGradleSourceService(
            environment = environment,
            storageService = storageService,
            indexService = indexService,
            httpClient = mockk<HttpClient>(relaxed = true),
            versionService = mockk<GradleVersionService>(relaxed = true)
        )
        val storagePath = environment.cacheDir.resolve("gradle-sources/9.0").createDirectories()
        val sources = MergedSourcesDir(
            storagePath = storagePath,
            sourcesPath = storagePath.resolve("sources").createDirectories(),
            metadataPath = storagePath.resolve("metadata").createDirectories()
        )
        sources.sources.resolve("Project.java").createFile()
        storagePath.resolve(".completed").createFile()

        assertFalse(sources.index.resolve(provider.markerFileName).exists(), "Plain resolved Gradle sources must start without an index marker")

        (1..3).map {
            async { with(ProgressReporter.NONE) { service.ensureIndexed(sources, provider) } }
        }.awaitAll()

        assertTrue(sources.index.resolve(provider.markerFileName).exists(), "On-demand indexing must publish the provider marker")
        assertTrue(sources.index.resolve(provider.name).exists(), "On-demand indexing must publish the provider directory")
        coVerify(exactly = 1) {
            with(any<ProgressReporter>()) { indexService.indexFiles(any(), any(), provider) }
        }
    }

    @Test
    fun `concurrent callers for one version queue behind the first and share its download`() = runTest {
        val environment = GradleMcpEnvironment(tempDir.resolve("working"))
        val projectRoot = tempDir.resolve("project").createDirectories()
        projectRoot.resolve("gradlew").createFile()
        val versionService = mockk<GradleVersionService>()
        coEvery { versionService.resolveVersion(any()) } returns "9.0"

        val sourceZip = ByteArrayOutputStream().also { bytes ->
            ZipOutputStream(bytes).use { zip ->
                zip.putNextEntry(ZipEntry("gradle-9.0/subprojects/core/src/main/java/Project.java"))
                zip.write("interface Project {}".toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()
        val downloads = AtomicInteger()
        val downloadStarted = CompletableDeferred<Unit>()
        val releaseDownload = CompletableDeferred<Unit>()
        val httpClient = HttpClient(MockEngine {
            downloads.incrementAndGet()
            downloadStarted.complete(Unit)
            releaseDownload.await()
            respond(sourceZip, HttpStatusCode.OK)
        })
        val service = DefaultGradleSourceService(
            environment = environment,
            storageService = DefaultSourceStorageService(environment),
            indexService = mockk<IndexService>(relaxed = true),
            httpClient = httpClient,
            versionService = versionService
        )

        val calls = (1..3).map {
            async { with(ProgressReporter.NONE) { service.getGradleSources(GradleProjectRoot(projectRoot.toString())) } }
        }
        // The other callers arrive while the first holds the version's download open.
        downloadStarted.await()
        releaseDownload.complete(Unit)
        val results = calls.awaitAll()

        assertEquals(1, downloads.get(), "Only the first caller may download the version's sources")
        assertEquals(1, results.toSet().size, "Every caller must get the same sources, got $results")
        assertTrue(results.first().sources.resolve("subprojects/core/src/main/java/Project.java").exists())
    }

    @Test
    fun `a failed download leaves no zip in the temp directory`() = runTest {
        val environment = GradleMcpEnvironment(tempDir.resolve("working"))
        val projectRoot = tempDir.resolve("project").createDirectories()
        projectRoot.resolve("gradlew").createFile()
        val version = "0.0.${System.nanoTime()}"
        val versionService = mockk<GradleVersionService>()
        coEvery { versionService.resolveVersion(any()) } returns version

        val httpClient = HttpClient(MockEngine { throw IOException("connection reset") })
        val service = DefaultGradleSourceService(
            environment = environment,
            storageService = DefaultSourceStorageService(environment),
            indexService = mockk<IndexService>(relaxed = true),
            httpClient = httpClient,
            versionService = versionService
        )

        assertFails {
            with(ProgressReporter.NONE) { service.getGradleSources(GradleProjectRoot(projectRoot.toString())) }
        }

        val leftover = Path(System.getProperty("java.io.tmpdir")).listDirectoryEntries("gradle-$version-src*")
        assertTrue(leftover.isEmpty(), "The failed download's zip must be deleted, found $leftover")
    }
}
