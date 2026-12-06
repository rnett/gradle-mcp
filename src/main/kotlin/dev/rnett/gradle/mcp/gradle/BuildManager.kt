package dev.rnett.gradle.mcp.gradle

import dev.rnett.gradle.mcp.gradle.build.Build
import dev.rnett.gradle.mcp.gradle.build.FinishedBuild
import dev.rnett.gradle.mcp.gradle.build.RunningBuild
import dev.rnett.gradle.mcp.gradle.build.freeze
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@OptIn(ExperimentalAtomicApi::class)
class BuildManager : AutoCloseable {
    // Random rather than counted, so an ID held from before a restart names no build instead of a newer one.
    fun newId() = BuildId("b-" + (1..ID_LENGTH).map { ID_CHARS.random() }.joinToString(""))

    private val builds = ConcurrentHashMap<BuildId, Build>()
    private val lastAccess = ConcurrentHashMap<BuildId, Instant>()
    private val latestFinished = AtomicReference<FinishedBuild?>(null)
    private val closed = AtomicBoolean(false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        scope.launch {
            while (isActive) {
                delay(1.minutes)
                cleanUp()
            }
        }
    }

    private fun cleanUp() {
        val now = Clock.System.now()
        val expired = lastAccess.filter { (id, access) ->
            val build = builds[id]
            (build == null || build.hasBuildFinished) && (now - access) > 60.minutes
        }.keys

        expired.forEach { stopAndRemove(it) }

        val stoppedBuilds = lastAccess.keys
            .mapNotNull { id -> builds[id]?.let { id to it } }
            .filter { it.second.hasBuildFinished }
            .sortedByDescending { lastAccess[it.first] ?: Instant.fromEpochMilliseconds(0) }

        if (stoppedBuilds.size > 1000) {
            stoppedBuilds.drop(1000).forEach { stopAndRemove(it.first) }
        }
    }

    private fun updateAccess(id: BuildId) {
        lastAccess[id] = Clock.System.now()
    }

    fun registerBuild(build: RunningBuild) {
        builds[build.id] = build
        updateAccess(build.id)
    }

    fun storeResult(result: FinishedBuild) {
        val frozen = result.freeze()
        builds[frozen.id] = frozen
        latestFinished.store(frozen)
        updateAccess(frozen.id)
    }

    fun getBuild(id: BuildId): Build? {
        val build = builds[id]
        if (build != null) {
            updateAccess(id)
        }
        return build
    }

    fun listRunningBuilds(): List<RunningBuild> {
        return builds.values.filterIsInstance<RunningBuild>().filter { it.isRunning }
    }

    fun stopAndRemove(id: BuildId) {
        val build = builds.remove(id)
        lastAccess.remove(id)
        // Use CAS to avoid wiping a concurrently-stored newer build.
        val current = latestFinished.load()
        if (current?.id == id) {
            latestFinished.compareAndSet(current, null)
        }
        if (build is RunningBuild && build.isRunning) {
            build.stop()
        }
    }

    fun require(buildId: BuildId?): Build {
        if (buildId == null)
            return latestFinished.load()
                ?: latestFinished(1).firstOrNull()
                ?: error("No latest result - this MCP server has not ran any builds that completed in the last 60m or that have been evicted")
        return getBuild(buildId) ?: throw IllegalArgumentException("Unknown or expired build ID: $buildId")
    }

    fun latestFinished(limit: Int = 1): List<FinishedBuild> {
        if (limit < 1) return emptyList()

        val results = builds.values.filterIsInstance<FinishedBuild>()
            .sortedByDescending { it.startTime }
            .take(limit)

        results.forEach { updateAccess(it.id) }
        return results
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        builds.values.filterIsInstance<RunningBuild>().forEach { it.stop() }
        scope.cancel()
    }

    private companion object {
        const val ID_LENGTH = 8
        const val ID_CHARS = "0123456789abcdefghijklmnopqrstuvwxyz"
    }
}
