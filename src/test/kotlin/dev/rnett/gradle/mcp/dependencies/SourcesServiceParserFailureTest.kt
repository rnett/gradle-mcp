package dev.rnett.gradle.mcp.dependencies

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import dev.rnett.gradle.mcp.GradleMcpEnvironment
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.dependencies.model.GradleConfigurationDependencies
import dev.rnett.gradle.mcp.dependencies.model.GradleDependency
import dev.rnett.gradle.mcp.dependencies.model.GradleProjectDependencies
import dev.rnett.gradle.mcp.dependencies.search.IndexEntry
import dev.rnett.gradle.mcp.dependencies.search.IndexService
import dev.rnett.gradle.mcp.dependencies.search.ParserUnavailableException
import dev.rnett.gradle.mcp.dependencies.search.SearchProvider
import dev.rnett.gradle.mcp.fixtures.dependencies.NoJdkSourceService
import dev.rnett.gradle.mcp.gradle.GradleProjectRoot
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.outputStream
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** How a failure while processing a project's dependencies reaches the caller, rather than being logged as one dependency's. */
class SourcesServiceParserFailureTest {

    @TempDir
    lateinit var tempDir: Path

    private val provider = mockk<SearchProvider>(relaxed = true).also {
        every { it.name } returns "declarations"
        every { it.indexVersion } returns 1
    }

    /** A project with one dependency whose sources jar holds [fileCount] Kotlin files. */
    private fun sourcesService(fileCount: Int, indexService: IndexService): DefaultSourcesService {
        val sourcesJar = tempDir.resolve("lib-sources.jar")
        ZipOutputStream(sourcesJar.outputStream()).use { zip ->
            repeat(fileCount) { i ->
                zip.putNextEntry(ZipEntry("p/File$i.kt"))
                zip.write("package p\nclass File$i".toByteArray())
                zip.closeEntry()
            }
        }
        val dep = GradleDependency(id = "com.example:lib:1.0", group = "com.example", name = "lib", version = "1.0", sourcesFile = sourcesJar)
        val project = GradleProjectDependencies(
            path = ":",
            sourceSets = emptyList(),
            repositories = emptyList(),
            configurations = listOf(GradleConfigurationDependencies(name = "compile", description = null, isResolvable = true, dependencies = listOf(dep)))
        )
        val depService = mockk<GradleDependencyService>()
        coEvery { with(any<ProgressReporter>()) { depService.downloadProjectSources(any(), any(), any(), any(), any()) } } returns project
        return DefaultSourcesService(depService, DefaultSourceStorageService(GradleMcpEnvironment(tempDir.resolve("mcp"))), indexService, NoJdkSourceService)
    }

    private suspend fun DefaultSourcesService.resolveWithIndexing() = with(ProgressReporter.NONE) {
        resolveAndProcessProjectSources(GradleProjectRoot(tempDir.resolve("project").createDirectories().toString()), ":", providerToIndex = provider)
    }

    @Test
    fun `a parser failure while indexing fails the resolve with that failure`() = runTest {
        val indexService = mockk<IndexService>(relaxed = true)
        coEvery { with(any<ProgressReporter>()) { indexService.indexFiles(any(), any(), any()) } } coAnswers {
            @Suppress("UNCHECKED_CAST")
            (invocation.args[2] as Flow<IndexEntry>).collect { throw ParserUnavailableException(IllegalStateException("offline")) }
            null
        }
        // More files than the indexing channel holds, so the walk is still sending when indexing fails.
        val sourcesService = sourcesService(fileCount = 200, indexService)

        // Not a per-dependency failure to log and skip, and not the cancelled channel, which would hide the cause.
        assertFailsWith<ParserUnavailableException> { sourcesService.resolveWithIndexing() }
    }

    @Test
    fun `a cancelled resolution stops without logging a dependency failure`() = runTest {
        val indexingStarted = CompletableDeferred<Unit>()
        val indexService = mockk<IndexService>(relaxed = true)
        coEvery { with(any<ProgressReporter>()) { indexService.indexFiles(any(), any(), any()) } } coAnswers {
            indexingStarted.complete(Unit)
            awaitCancellation()
        }
        val sourcesService = sourcesService(fileCount = 1, indexService)
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val logger = LoggerFactory.getLogger(DefaultSourcesService::class.java) as Logger
        logger.addAppender(appender)
        try {
            val resolution = async { sourcesService.resolveWithIndexing() }
            indexingStarted.await()
            resolution.cancelAndJoin()

            assertTrue(resolution.isCancelled)
            val failures = appender.list.map { it.formattedMessage }.filter { it.startsWith("Failed to process base CAS entry") }
            assertTrue(failures.isEmpty(), "A cancellation is not a dependency's failure, but was logged as: $failures")
        } finally {
            logger.detachAppender(appender)
        }
    }
}
