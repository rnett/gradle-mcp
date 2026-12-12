package dev.rnett.gradle.mcp.tools.skills

import dev.rnett.gradle.mcp.expandPath
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.slf4j.LoggerFactory
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream
import kotlin.io.path.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * Finds the agents' skills directories holding copies of our skills older than the ones this server ships, and words
 * the note a call's result ends with. Each directory is looked at once per MCP session.
 */
class InstalledSkillsCheck(
    private val home: Path = Path(System.getProperty("user.home")),
    private val envProjectRoot: String? = System.getenv("GRADLE_MCP_PROJECT_ROOT"),
    private val shippedVersions: () -> Map<String, List<Int>> = { bundledSkillVersions },
) {
    private val looked = ConcurrentHashMap.newKeySet<Pair<String, Path>>()

    /** The note for a call in [sessionId] with these raw [arguments], or null when no directory it hasn't yet looked at in that session is stale. */
    fun note(sessionId: String, arguments: JsonObject?): String? {
        val stale = directories(projectRoot(arguments)).filter { dir ->
            looked.add(sessionId to dir) && isStale(dir)
        }
        if (stale.isEmpty()) return null
        return stale.joinToString("\n") { dir ->
            "The Gradle skills installed in $dir are older than this server's. `install_gradle_skills` with directory $dir updates them."
        }
    }

    // The same precedence as GradleProjectRootInput.resolve.
    private fun projectRoot(arguments: JsonObject?): Path? {
        val root = (arguments?.get("projectRoot") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: envProjectRoot?.takeIf { it.isNotBlank() }
            ?: return null
        return try {
            Path(root.expandPath())
        } catch (e: Exception) {
            LOGGER.debug("Not checking skills in project root {}", root, e)
            null
        }
    }

    private fun directories(projectRoot: Path?): List<Path> =
        (USER_DIRECTORIES.map { home.resolve(it) } + projectRoot?.let { root -> PROJECT_DIRECTORIES.map { root.resolve(it) } }.orEmpty())
            .map { it.toAbsolutePath().normalize() }
            .distinct()

    private fun isStale(dir: Path): Boolean {
        val skillDirs = try {
            if (!dir.isDirectory()) return false
            dir.listDirectoryEntries()
        } catch (e: Exception) {
            LOGGER.debug("Couldn't list skills directory {}", dir, e)
            return false
        }
        val shipped = try {
            shippedVersions()
        } catch (e: Exception) {
            LOGGER.debug("Couldn't read the shipped skills' versions", e)
            return false
        }
        return skillDirs.any { skillDir ->
            val shippedVersion = shipped[skillDir.name] ?: return@any false
            try {
                val skillMd = skillDir.resolve("SKILL.md")
                if (!skillMd.isRegularFile()) return@any false
                val metadata = readSkillMetadata(skillMd.readText())
                metadata.isOurs && isOlderThan(metadata.version, shippedVersion)
            } catch (e: Exception) {
                LOGGER.debug("Couldn't read installed skill {}", skillDir, e)
                false
            }
        }
    }

    companion object {
        private val LOGGER = LoggerFactory.getLogger(InstalledSkillsCheck::class.java)

        // The targeted agents' skills directories (design/research/agent-skills-clients.md).
        private val USER_DIRECTORIES = listOf(
            ".claude/skills",
            ".agents/skills",
            ".config/opencode/skills",
            ".pi/agent/skills",
            ".gemini/config/skills",
            ".gemini/antigravity-cli/skills",
            ".gemini/skills",
        )
        private val PROJECT_DIRECTORIES = listOf(
            ".claude/skills",
            ".agents/skills",
            ".opencode/skills",
            ".pi/skills",
        )

        private val bundledSkillVersions: Map<String, List<Int>> by lazy {
            val versions = mutableMapOf<String, List<Int>>()
            val zip = InstalledSkillsCheck::class.java.classLoader.getResourceAsStream("skills.zip")
                ?: error("skills.zip resource not found")
            ZipInputStream(zip).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val parts = entry.name.split('/')
                    if (parts.size == 2 && parts[1] == "SKILL.md") {
                        readSkillMetadata(zis.readBytes().decodeToString()).version?.let(::parseSkillVersion)?.let {
                            versions[parts[0]] = it
                        }
                    }
                    entry = zis.nextEntry
                }
            }
            versions
        }
    }
}
