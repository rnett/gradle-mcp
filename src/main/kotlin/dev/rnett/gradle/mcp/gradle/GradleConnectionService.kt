package dev.rnett.gradle.mcp.gradle

import org.gradle.tooling.GradleConnector
import org.gradle.tooling.ProjectConnection
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

interface GradleConnectionService : AutoCloseable {
    fun connect(projectRoot: Path): ProjectConnection
}

class DefaultGradleConnectionService(
    private val gradleUserHome: Path? = null
) : GradleConnectionService {
    // A GradleConnector isn't thread-safe (connect() sets its distribution lazily), so each use of one in the map holds
    // its monitor. The ProjectConnections it returns are thread-safe and are used without it.
    internal val connectors = ConcurrentHashMap<Path, GradleConnector>()

    override fun connect(projectRoot: Path): ProjectConnection {
        val connector = connectors.computeIfAbsent(projectRoot) {
            GradleConnector.newConnector()
                .forProjectDirectory(it.toFile())
                .also { c ->
                    if (gradleUserHome != null) {
                        c.useGradleUserHomeDir(gradleUserHome.toFile())
                    }
                }
        }
        return synchronized(connector) { connector.connect() }
    }

    override fun close() {
        for (connector in connectors.values) {
            runCatching { synchronized(connector) { connector.disconnect() } }
        }
        connectors.clear()
    }
}
