package dev.rnett.gradle.mcp.maven

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

interface DepsDevService {
    /**
     * The package's versions, newest first with undated ones before all others, or `null` when deps.dev has no such package.
     * Throws [DepsDevStatusException] for any other non-success status.
     */
    suspend fun getMavenVersions(group: String, artifact: String): List<DepsDevVersion>?
}

data class DepsDevVersion(
    val version: String,
    val publishedAt: LocalDate?
)

class DepsDevStatusException(val status: HttpStatusCode) : Exception(
    if (status == HttpStatusCode.TooManyRequests)
        "deps.dev answered $status: it is turning requests away because it's busy, so wait a little before retrying"
    else
        "deps.dev answered $status"
)

class DefaultDepsDevService(private val client: HttpClient) : DepsDevService {
    override suspend fun getMavenVersions(group: String, artifact: String): List<DepsDevVersion>? {
        val url = "https://api.deps.dev/v3/systems/maven/packages/$group%3A$artifact"
        val response = client.get(url)
        if (response.status == HttpStatusCode.NotFound) return null
        if (!response.status.isSuccess()) throw DepsDevStatusException(response.status)
        return response
            .body<DepsDevPackageResponse>()
            .versions
            .map { v ->
                DepsDevVersion(
                    version = v.versionKey.version,
                    publishedAt = v.publishedAt?.let { Instant.parse(it).atZone(ZoneOffset.UTC).toLocalDate() }
                )
            }
            // Undated versions first: Maven Central dates a release only once its weekly index updates.
            .sortedWith(compareBy(nullsFirst(reverseOrder())) { it.publishedAt })
    }
}

@Serializable
data class DepsDevPackageResponse(
    val versions: List<DepsDevVersionEntry> = emptyList()
)

@Serializable
data class DepsDevVersionEntry(
    val versionKey: DepsDevVersionKey,
    val publishedAt: String? = null
)

@Serializable
data class DepsDevVersionKey(
    val system: String = "",
    val name: String = "",
    val version: String
)
