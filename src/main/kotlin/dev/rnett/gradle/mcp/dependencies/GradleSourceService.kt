package dev.rnett.gradle.mcp.dependencies

import dev.rnett.gradle.mcp.GradleMcpEnvironment
import dev.rnett.gradle.mcp.GradleVersionService
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.dependencies.model.MergedSourcesDir
import dev.rnett.gradle.mcp.dependencies.model.SourcesDir
import dev.rnett.gradle.mcp.dependencies.search.SearchProvider
import dev.rnett.gradle.mcp.dependencies.search.indexSources
import dev.rnett.gradle.mcp.dependencies.search.markerFileName
import dev.rnett.gradle.mcp.gradle.GradleProjectRoot
import dev.rnett.gradle.mcp.tools.GradlePathUtils
import dev.rnett.gradle.mcp.utils.FileLockManager
import dev.rnett.gradle.mcp.withPhase
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.onDownload
import io.ktor.client.plugins.timeout
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.nio.file.FileSystems
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.outputStream
import kotlin.time.measureTime

interface GradleSourceService {
    context(progress: ProgressReporter)
    suspend fun getGradleSources(projectRoot: GradleProjectRoot, forceDownload: Boolean = false, fresh: Boolean = false, providerToIndex: SearchProvider? = null): SourcesDir

    /** Materializes [provider]'s index for already-resolved Gradle-owned sources. */
    context(progress: ProgressReporter)
    suspend fun ensureIndexed(sources: MergedSourcesDir, provider: SearchProvider)
}

@OptIn(ExperimentalPathApi::class)
class DefaultGradleSourceService(
    private val environment: GradleMcpEnvironment,
    private val storageService: SourceStorageService,
    private val indexService: dev.rnett.gradle.mcp.dependencies.search.IndexService,
    private val httpClient: HttpClient,
    private val versionService: GradleVersionService
) : GradleSourceService {
    companion object {
        private val LOGGER = LoggerFactory.getLogger(DefaultGradleSourceService::class.java)
        private const val GRADLE_DIST_URL_TEMPLATE = "https://services.gradle.org/distributions/gradle-%s-src.zip"
    }

    private val gradleSourcesDir = environment.cacheDir.resolve("gradle-sources")

    /**
     * Taken before the version's file lock, so callers in this server queue here instead of polling the lock against
     * its timeout while another downloads and indexes. Not re-entrant: neither function may call the other under it.
     */
    private val versionMutexes = ConcurrentHashMap<Path, Mutex>()

    private fun mutexFor(storagePath: Path): Mutex = versionMutexes.computeIfAbsent(storagePath) { Mutex() }

    init {
        gradleSourcesDir.createDirectories()
    }

    @OptIn(ExperimentalPathApi::class)
    context(progress: ProgressReporter)
    override suspend fun getGradleSources(projectRoot: GradleProjectRoot, forceDownload: Boolean, fresh: Boolean, providerToIndex: SearchProvider?): SourcesDir = withContext(Dispatchers.IO) {
        val rootPath = GradlePathUtils.getRootProjectPath(projectRoot)
        val inputVersion = GradlePathUtils.getGradleVersion(rootPath)
        val version = versionService.resolveVersion(inputVersion)

        val storagePath = gradleSourcesDir.resolve(version)
        val lockFile = storageService.getLockFile(storagePath)
        val targetDir = MergedSourcesDir(storagePath, storagePath.resolve("sources"), storagePath.resolve("metadata"))
        val markerFile = storagePath.resolve(".completed")

        mutexFor(storagePath).withLock {
            if (!forceDownload && !fresh) {
                val cached = FileLockManager.withLock(lockFile, shared = true) {
                    if (markerFile.exists()) {
                        if (providerToIndex == null || targetDir.index.resolve(providerToIndex.markerFileName).exists()) {
                            targetDir
                        } else null
                    } else null
                }
                if (cached != null) return@withContext cached
            }

            FileLockManager.withLock(lockFile, shared = false) {
                if (markerFile.exists() && !forceDownload && !fresh) {
                    if (providerToIndex != null && !targetDir.index.resolve(providerToIndex.markerFileName).exists()) {
                        indexInternal(targetDir, providerToIndex)
                    }
                    return@withLock targetDir
                }

                if (forceDownload || fresh) {
                    LOGGER.info("Refreshing Gradle sources for version $version")
                    storagePath.deleteRecursively()
                }

                storagePath.createDirectories()
                val sourceZip = try {
                    downloadGradleSources(version)
                } catch (e: Exception) {
                    LOGGER.error("Failed to download Gradle sources for version $version", e)
                    throw e
                }

                try {
                    extractAndIndex(version, sourceZip, targetDir, providerToIndex)
                    markerFile.createFile()
                    targetDir
                } catch (e: Exception) {
                    LOGGER.error("Failed to extract and index Gradle sources for version $version", e)
                    storagePath.deleteRecursively()
                    throw e
                } finally {
                    sourceZip.deleteIfExists()
                }
            }
        }
    }

    context(progress: ProgressReporter)
    override suspend fun ensureIndexed(sources: MergedSourcesDir, provider: SearchProvider) = withContext(Dispatchers.IO) {
        val markerFile = sources.storagePath.resolve(".completed")
        val providerMarker = sources.index.resolve(provider.markerFileName)
        val lockFile = storageService.getLockFile(sources.storagePath)

        mutexFor(sources.storagePath).withLock {
            val indexed = FileLockManager.withLock(lockFile, shared = true) {
                require(markerFile.exists()) { "Gradle sources are not resolved at ${sources.storagePath}" }
                providerMarker.exists()
            }
            if (indexed) return@withContext

            FileLockManager.withLock(lockFile, shared = false) {
                require(markerFile.exists()) { "Gradle sources are not resolved at ${sources.storagePath}" }
                if (!providerMarker.exists()) {
                    indexInternal(sources, provider)
                }
            }
        }
    }
    context(progress: ProgressReporter)
    private suspend fun downloadGradleSources(version: String): Path {
        val url = GRADLE_DIST_URL_TEMPLATE.format(version)
        val tempZip = withContext(Dispatchers.IO) {
            Files.createTempFile("gradle-$version-src", ".zip")
        }

        val downloadProgress = progress.withPhase("DOWNLOADING")

        val duration = try {
            measureTime {
                LOGGER.info("Downloading Gradle sources from $url to $tempZip")
                httpClient.prepareGet(url) {
                    // The request timeout would cover the whole body; the socket timeout still catches a stalled download.
                    timeout { requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS }
                    onDownload { bytesSentTotal, contentLength ->
                        downloadProgress.report(bytesSentTotal.toDouble(), contentLength?.toDouble(), "Downloading Gradle $version source distribution")
                    }
                }.execute { response ->
                    if (!response.status.isSuccess()) {
                        throw IllegalStateException("Failed to download Gradle sources from $url: ${response.status}")
                    }

                    response.bodyAsChannel().toInputStream().use { input ->
                        tempZip.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            tempZip.deleteIfExists()
            throw e
        }

        LOGGER.info("Downloaded Gradle sources in $duration")
        return tempZip
    }

    context(progress: ProgressReporter)
    private suspend fun indexInternal(targetDir: MergedSourcesDir, providerToIndex: SearchProvider? = null) {
        if (providerToIndex == null) return
        LOGGER.info("Indexing Gradle sources at ${targetDir.sources}")
        val duration = measureTime {
            indexSources(indexService, targetDir.metadataPath, targetDir.sources, providerToIndex)
        }
        LOGGER.info("Indexed Gradle sources in $duration")
    }

    context(progress: ProgressReporter)
    private suspend fun extractAndIndex(version: String, sourceZip: Path, targetDir: MergedSourcesDir, providerToIndex: SearchProvider? = null) {
        targetDir.sources.createDirectories()

        val extractionProgress = progress.withPhase("PROCESSING")
        extractionProgress.report(0.0, 1.0, "Extracting Gradle $version sources")

        LOGGER.info("Extracting Gradle sources from $sourceZip to ${targetDir.sources}")
        with(extractionProgress) {
            ArchiveExtractor.extractInto(targetDir.sources, sourceZip, skipSingleFirstDir = true)
        }

        withContext(Dispatchers.IO) {
            cleanupGradleSources(targetDir.sources)
        }

        extractionProgress.report(1.0, 1.0, "Extracted Gradle $version sources")

        indexInternal(targetDir, providerToIndex)
    }

    @OptIn(ExperimentalPathApi::class)
    private fun cleanupGradleSources(root: Path) {
        val fs = FileSystems.getDefault()
        val buildLogicMatcher = fs.getPathMatcher("glob:build-logic*")
        val excludedRootDirs = listOf("gradle", "testing")

        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                val relative = root.relativize(dir)
                val fileName = dir.name

                // Root-level exclusions
                if (relative.parent == null) {
                    if (buildLogicMatcher.matches(kotlin.io.path.Path(fileName)) || fileName in excludedRootDirs) {
                        LOGGER.trace("Deleting excluded root directory: $relative")
                        dir.deleteRecursively()
                        return FileVisitResult.SKIP_SUBTREE
                    }
                }

                // Any src/subfolder that is NOT main
                if (dir.parent?.name == "src" && fileName != "main") {
                    LOGGER.trace("Deleting non-main source directory: $relative")
                    dir.deleteRecursively()
                    return FileVisitResult.SKIP_SUBTREE
                }

                return FileVisitResult.CONTINUE
            }
        })
    }
}
