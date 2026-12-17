package dev.rnett.gradle.mcp.gradle

import dev.rnett.gradle.mcp.BuildConfig
import dev.rnett.gradle.mcp.hash
import dev.rnett.gradle.mcp.unpackFile
import java.nio.file.Path
import kotlin.io.path.absolute

interface BundledJarProvider {
    fun extractAllJars(): List<Path>
    fun extractJar(resourceName: String): Path
}

/** Unpacks the bundled jars into [jarsDir], named by their content hash. */
open class DefaultBundledJarProvider(private val jarsDir: Path) : BundledJarProvider {

    private fun listJars(): List<String> {
        return BuildConfig.BUNDLED_JARS.split(",").filter { it.isNotBlank() }
    }

    /**
     * Extracts all bundled JARs from resources to the working directory.
     * Returns a list of absolute paths to the extracted JARs.
     */
    override fun extractAllJars(): List<Path> {
        return listJars().map { extractJar(it) }
    }

    /**
     * Extracts a bundled JAR from resources to [jarsDir] and marks it used.
     * Returns the absolute path to the extracted JAR.
     */
    override fun extractJar(resourceName: String): Path {
        val inputStream = this::class.java.classLoader.getResourceAsStream(resourceName)
            ?: throw IllegalArgumentException("Resource not found: $resourceName")

        val bytes = inputStream.use { it.readAllBytes() }
        val hash = bytes.hash()
        val extension = resourceName.substringAfterLast(".", "jar")
        val baseName = resourceName.substringBeforeLast(".").replace("/", "-").replace("\\", "-")
        val targetPath = jarsDir.resolve("$baseName-$hash.$extension")

        return unpackFile(targetPath, bytes).absolute()
    }
}
