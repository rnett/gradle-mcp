package dev.rnett.gradle.mcp.gradle

import dev.rnett.gradle.mcp.BuildConfig
import dev.rnett.gradle.mcp.GradleMcpEnvironment
import dev.rnett.gradle.mcp.gradle.InitScriptProvider.Companion.allInitScripts
import dev.rnett.gradle.mcp.hash
import dev.rnett.gradle.mcp.unpackFile
import org.slf4j.LoggerFactory
import java.nio.file.Path
import kotlin.io.path.absolute

interface InitScriptProvider {
    fun extractInitScripts(scriptNames: List<String>): List<Path>

    companion object {
        fun allInitScripts(): List<String> {
            return BuildConfig.ALL_INIT_SCRIPTS.split("|")
        }
    }
}

/** Unpacks the init scripts into [initScriptsDir], named by their content hash. */
class DefaultInitScriptProvider(
    private val initScriptsDir: Path = GradleMcpEnvironment.fromEnv().initScriptsDir
) : InitScriptProvider {

    companion object {
        private val LOGGER = LoggerFactory.getLogger(DefaultInitScriptProvider::class.java)
        private const val RESOURCE_PATH = "init-scripts"
    }

    /**
     * Extracts requested init scripts from resources to [initScriptsDir] and marks them used.
     * Returns a list of absolute paths to the extracted scripts.
     */
    override fun extractInitScripts(scriptNames: List<String>): List<Path> {
        val resourceNames = allInitScripts()

        return buildList {

            scriptNames.forEach { requestedName ->
                val resourceName = resourceNames.find { it == "$requestedName.init.gradle.kts" || it == "$requestedName.init.gradle" }
                if (resourceName == null) {
                    LOGGER.warn("Init script $requestedName not found in resources")
                    return@forEach
                }

                val resourcePath = "$RESOURCE_PATH/$resourceName"
                val inputStream = this::class.java.classLoader.getResourceAsStream(resourcePath)
                if (inputStream == null) {
                    LOGGER.warn("Resource not found: $resourcePath")
                    return@forEach
                }

                val bytes = inputStream.use { it.readAllBytes() }
                val hash = bytes.hash()

                val extension = if (resourceName.endsWith(".kts")) ".init.gradle.kts" else ".init.gradle"
                val baseName = resourceName.removeSuffix(extension)
                val targetPath = initScriptsDir.resolve("$baseName-$hash$extension")

                try {
                    unpackFile(targetPath, bytes)
                } catch (e: Exception) {
                    LOGGER.warn("Failed to extract init script $resourceName", e)
                }

                add(targetPath.absolute())
            }
        }
    }
}
