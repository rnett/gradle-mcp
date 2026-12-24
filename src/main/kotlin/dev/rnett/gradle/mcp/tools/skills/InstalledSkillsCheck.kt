package dev.rnett.gradle.mcp.tools.skills

import dev.rnett.gradle.mcp.expandPath
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.slf4j.LoggerFactory
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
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
        val updates = stale.map { dir ->
            "The Gradle skills installed in $dir are older than this server's. `install_gradle_skills` with directory $dir updates them."
        }
        return (updates + IF_SERVED).joinToString("\n")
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

        // Only the agent can see whether its client loaded the served skills, so the note leaves that to it.
        private const val IF_SERVED =
            "If your skill list also has these skills from this server, such as `gradle:using-gradle`, don't update the copies yet. " +
                "Ask the developer whether to update them or delete them, and say that another agent reading the same directory, scripted runs, " +
                "or sessions that don't load the server's skills may still use them. " +
                "To delete them, remove the skill folders there whose `SKILL.md` names $AUTHOR_URL as its author, and no others."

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
            buildMap {
                readBundledSkills().forEach { (name, files) ->
                    readSkillMetadata(files.getValue("SKILL.md").decodeToString()).version?.let(::parseSkillVersion)?.let { put(name, it) }
                }
            }
        }
    }
}
