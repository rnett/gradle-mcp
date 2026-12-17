package dev.rnett.gradle.mcp.gradle

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant
import kotlin.io.path.absolute
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.name
import kotlin.io.path.setLastModifiedTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BundledJarProviderTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `extracting a jar creates file in working dir`() {
        // Use a resource that actually exists in the classpath for sure during tests.
        // We know init scripts are there.
        val resource = "init-scripts/repl-env.init.gradle.kts"
        val provider = DefaultBundledJarProvider(tempDir)
        val jarPath = provider.extractJar(resource)

        assert(jarPath.exists())
        assert(jarPath.name.startsWith("init-scripts-repl-env.init.gradle"))
    }

    @Test
    fun `extracting twice returns the same path and doesn't fail`() {
        val resource = "init-scripts/repl-env.init.gradle.kts"
        val provider = DefaultBundledJarProvider(tempDir)
        val jarPath1 = provider.extractJar(resource)
        val jarPath2 = provider.extractJar(resource)

        assert(jarPath1 == jarPath2)
    }

    @Test
    fun `extracting marks an existing jar used and writes a missing one again, in the folder given`() {
        val resource = "init-scripts/repl-env.init.gradle.kts"
        val provider = DefaultBundledJarProvider(tempDir)
        val path = provider.extractJar(resource)
        assertEquals(tempDir.absolute(), path.parent)

        path.setLastModifiedTime(FileTime.from(Instant.now().minus(Duration.ofDays(40))))
        provider.extractJar(resource)
        assertTrue(path.getLastModifiedTime().toInstant().isAfter(Instant.now().minus(Duration.ofMinutes(1))))

        path.deleteExisting()
        assertEquals(path, provider.extractJar(resource))
        assertTrue(path.exists())
    }
}
