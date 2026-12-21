package dev.rnett.gradle.mcp.gradle

import org.gradle.tooling.GradleConnector
import org.gradle.tooling.ProjectConnection
import java.nio.file.Path
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.inputStream
import kotlin.io.path.isRegularFile

interface GradleConnectionService : AutoCloseable {
    fun connect(projectRoot: Path): ProjectConnection
}

class DefaultGradleConnectionService(
    private val gradleUserHome: Path? = null
) : GradleConnectionService {
    /**
     * A connector picks its Gradle distribution from the wrapper on its first connect and keeps it, so a connector is
     * kept per root and wrapper distribution: a changed wrapper gets a new one. The old one stays until [close], since a
     * build may still be running on it.
     */
    internal data class Key(val projectRoot: Path, val wrapperDistributionUrl: String?)

    // A GradleConnector isn't thread-safe (connect() sets its distribution lazily), so each use of one in the map holds
    // its monitor. The ProjectConnections it returns are thread-safe and are used without it.
    internal val connectors = ConcurrentHashMap<Key, GradleConnector>()

    override fun connect(projectRoot: Path): ProjectConnection {
        val connector = connectors.computeIfAbsent(Key(projectRoot, wrapperDistributionUrl(projectRoot))) {
            GradleConnector.newConnector()
                .forProjectDirectory(it.projectRoot.toFile())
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

private fun wrapperDistributionUrl(projectRoot: Path): String? {
    val wrapperProps = projectRoot.resolve("gradle/wrapper/gradle-wrapper.properties")
    if (!wrapperProps.isRegularFile()) return null
    val props = Properties()
    wrapperProps.inputStream().use { props.load(it) }
    return props.getProperty("distributionUrl")
}
