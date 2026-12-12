package dev.rnett.gradle.mcp.dependencies.gradle

import dev.rnett.gradle.mcp.GradleMcpEnvironment
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.withPhase
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.onDownload
import io.ktor.client.plugins.timeout
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.exists

/** Gradle publishes no docs archive for [version]: its download ended in a 404, so the version name is wrong rather than the network. */
class GradleDocsNotFoundException(val version: String, val url: String) : Exception("Gradle publishes no docs archive for $version at $url")

interface DistributionDownloaderService {
    context(progress: ProgressReporter)
    suspend fun downloadDocs(version: String): Path
}

class DefaultDistributionDownloaderService(
    private val httpClient: HttpClient,
    private val environment: GradleMcpEnvironment,
    private val baseUrl: String = "https://services.gradle.org/distributions/"
) : DistributionDownloaderService {

    private val mutex = Mutex()

    context(progress: ProgressReporter)
    override suspend fun downloadDocs(version: String): Path {
        val fileName = "gradle-$version-docs.zip"
        val destination = environment.cacheDir.resolve("reading_gradle_docs").resolve(version).resolve(fileName)

        if (destination.exists()) {
            return destination
        }

        val downloadProgress = progress.withPhase("DOWNLOADING")

        mutex.withLock {
            if (destination.exists()) {
                return destination
            }

            withContext(Dispatchers.IO) {
                Files.createDirectories(destination.parent)
                val partFile = destination.parent.resolve("$fileName.part")
                val url = "$baseUrl$fileName"

                try {
                    httpClient.prepareGet(url) {
                        // The request timeout would cover the whole body; the socket timeout still catches a stalled download.
                        timeout { requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS }
                        onDownload { bytesSentTotal: Long, contentLength: Long? ->
                            downloadProgress.report(bytesSentTotal.toDouble(), contentLength?.toDouble(), "Downloading Gradle $version documentation")
                        }
                    }.execute { response ->
                        // A missing archive reaches its 404 through a redirect, which the client follows, so this is the final status.
                        if (response.status == HttpStatusCode.NotFound) {
                            throw GradleDocsNotFoundException(version, url)
                        }
                        if (response.status.value !in 200..299) {
                            throw RuntimeException("Failed to download docs from $url: ${response.status}")
                        }

                        partFile.toFile().outputStream().buffered().use { output ->
                            response.bodyAsChannel().toInputStream().copyTo(output)
                        }
                    }

                    Files.move(partFile, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (e: Exception) {
                    Files.deleteIfExists(partFile)
                    throw e
                }
            }
        }

        return destination
    }
}
