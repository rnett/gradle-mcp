package dev.rnett.gradle.mcp.fixtures

import dev.rnett.gradle.mcp.utils.FileUtils
import org.gradle.tooling.GradleConnector
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories

object SharedTestInfrastructure {
    /**
     * Keeps this JVM's Gradle daemons alive until it exits. When the last open connector in a JVM
     * disconnects, the Tooling API stops every daemon the JVM started, and test providers close
     * after each class or test, so without this every close throws away the warm daemons. The
     * Tooling API counts connectors, not connections: never call `connect()` on it.
     */
    private val heldConnector: GradleConnector = GradleConnector.newConnector()

    private val sharedWorkingDirDelegate = lazy {
        val configured = System.getProperty("GRADLE_MCP_TEST_SCRATCH_DIR")
        val root = if (!configured.isNullOrBlank()) Path.of(configured).createDirectories() else Path.of(System.getProperty("java.io.tmpdir"))
        Files.createTempDirectory(root, "gradle-mcp-shared-")
    }

    /**
     * This JVM's scratch directory, deleted when the JVM exits. It lives under the directory named by
     * the `GRADLE_MCP_TEST_SCRATCH_DIR` system property, which the test tasks in `build.gradle.kts`
     * set to a directory under `build/` and clear before each run; if the property is unset it falls
     * back to the system temp directory.
     */
    val sharedWorkingDir: Path by sharedWorkingDirDelegate

    init {
        Runtime.getRuntime().addShutdownHook(Thread {
            heldConnector.disconnect()
            if (sharedWorkingDirDelegate.isInitialized()) {
                // Holds test Gradle user homes, whose wrapper/dists links into the shared distributions.
                // Best effort: a daemon may still hold a file, and the next test run clears what is left.
                try {
                    FileUtils.deleteTreeWithoutFollowingLinks(sharedWorkingDir)
                } catch (_: Exception) {
                }
            }
        })
    }

    val sharedMcpWorkingDir: Path by lazy {
        sharedWorkingDir.resolve("mcp-working-dir").createDirectories()
    }

    /**
     * A stable, build-owned directory holding Gradle wrapper distributions shared by every
     * controlled test Gradle user home ([dev.rnett.gradle.mcp.fixtures.gradle.TestGradleUserHome]).
     *
     * The path comes from the `GRADLE_MCP_TEST_SHARED_DISTS_DIR` system property set by the test
     * tasks in `build.gradle.kts` (a directory under `build/`), which is stable across forks and
     * runs (until `clean`); if the property is unset the directory falls back to a per-fork temp
     * location. Because the property value is a build-owned path, it is never the developer's real
     * user home, so controlled homes never touch the developer's `~/.gradle`.
     */
    val sharedDistsDir: Path by lazy {
        val configured = System.getProperty("GRADLE_MCP_TEST_SHARED_DISTS_DIR")
        val dir = if (!configured.isNullOrBlank()) Path.of(configured) else sharedWorkingDir.resolve("gradle-dists")
        dir.createDirectories()
        dir
    }
}
