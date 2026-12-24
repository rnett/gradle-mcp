package dev.rnett.gradle.mcp.tools.skills

import dev.rnett.gradle.mcp.mcp.McpServerComponent
import dev.rnett.gradle.mcp.mcp.ToolCallResult
import dev.rnett.gradle.mcp.tools.ToolNames
import io.github.smiley4.schemakenerator.core.annotations.Description
import io.modelcontextprotocol.kotlin.sdk.ExperimentalMcpApi
import io.modelcontextprotocol.kotlin.sdk.server.Server
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.slf4j.LoggerFactory
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipInputStream
import kotlin.time.Duration

class SkillTools : McpServerComponent(
    "Skill Tools",
    "Tools for managing Gradle MCP skills."
) {

    companion object {
        private val LOGGER = LoggerFactory.getLogger(SkillTools::class.java)
    }

    @Serializable
    data class InstallSkillsArgs(
        @Description("The absolute path of the agent's skills directory. `~` isn't expanded, so give the full path.")
        val directory: String,
        @Description("Replaces skills this server installed earlier in the directory (default true); with false, a skill whose directory already exists is skipped.")
        val replaceOld: Boolean = true
    )

    init {
        tool<InstallSkillsArgs, String>(
        ToolNames.INSTALL_GRADLE_SKILLS,
        """
            |Installs or updates this server's agent skills, which teach Gradle workflows with these tools, into an agent's skills directory, one subdirectory with a `SKILL.md` per skill.
            |Installed copies don't update with the server, so call this again after the server updates, or when a result says the copies in a directory are older.
            |An agent whose skill list already has these skills from this server, such as `gradle:using-gradle`, needs no copies, unless the developer wants them for another agent, scripted runs or sessions without the server's skills.
        """.trimMargin()
    ) { args, _ ->
        val targetDir = File(args.directory)
        if (!targetDir.exists()) {
            if (!targetDir.mkdirs()) {
                throw IllegalStateException("Failed to create target directory: ${args.directory}")
            }
        }

        if (targetDir.isFile) {
            throw IllegalStateException("Target directory is a file: ${targetDir.absolutePath}")
        }

        val (installedSkills, skippedSkills) = openSkillsZip().use { installSkills(it, targetDir, args.replaceOld) }

        ToolCallResult(buildString {
            if (installedSkills.isNotEmpty()) {
                appendLine("Successfully installed ${installedSkills.size} skills to ${targetDir.absolutePath}:")
                installedSkills.sorted().forEach {
                    appendLine("- $it")
                }
            }
            if (skippedSkills.isNotEmpty()) {
                if (installedSkills.isNotEmpty()) appendLine()
                if (args.replaceOld) {
                    appendLine("Skipped ${skippedSkills.size} existing skills this server didn't install:")
                } else {
                    appendLine("Skipped ${skippedSkills.size} existing skills (use replaceOld=true to replace skills from this server):")
                }
                skippedSkills.sorted().forEach {
                    appendLine("- $it")
                }
            }
        })
    }
    }

    /** Also serves the shipped skills through MCP's skills extension, for clients that load skills from a server. */
    @OptIn(ExperimentalMcpApi::class)
    override fun register(
        server: Server,
        json: Json,
        callBound: (clientName: String?) -> Duration?,
        resultNote: (sessionId: String, arguments: JsonObject?) -> String?,
    ) {
        super.register(server, json, callBound, resultNote)
        readBundledSkills().forEach { (name, files) ->
            server.addSkill("skill://$name/SKILL.md", skillFrontMatter(files.getValue("SKILL.md").decodeToString()), files)
        }
    }
}

internal data class SkillInstallResult(val installed: Set<String>, val skipped: Set<String>)

private fun isInstalledByThisServer(skillDir: File): Boolean {
    val skillFile = File(skillDir, "SKILL.md")
    return skillFile.exists() && readSkillMetadata(skillFile.readText()).isOurs
}

/**
 * Extracts every skill into a staging directory inside [targetDir] before touching any installed skill, then swaps
 * each one in by rename, so a failed write leaves the old copies in place rather than leaving skills missing.
 */
internal fun installSkills(skillsZip: InputStream, targetDir: File, replaceOld: Boolean): SkillInstallResult {
    val target = targetDir.toPath()
    val replaceable = if (replaceOld) {
        targetDir.listFiles { file -> file.isDirectory }.orEmpty().filter(::isInstalledByThisServer).map { it.name }.toSet()
    } else {
        emptySet()
    }

    val installed = sortedSetOf<String>()
    val skipped = sortedSetOf<String>()
    val staging = Files.createTempDirectory(target, ".gradle-mcp-skills-")
    try {
        ZipInputStream(skillsZip).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val skillName = entry.name.substringBefore("/")
                    if (skillName in replaceable || !Files.exists(target.resolve(skillName))) {
                        val stagedFile = staging.resolve(entry.name)
                        Files.createDirectories(stagedFile.parent)
                        Files.copy(zis, stagedFile)
                        installed.add(skillName)
                    } else {
                        skipped.add(skillName)
                    }
                }
                entry = zis.nextEntry
            }
        }

        // Old copies that no longer ship are removed too.
        val replaced = Files.createDirectory(staging.resolve(".replaced"))
        (replaceable + installed).forEach { skillName ->
            if (skillName in replaceable) Files.move(target.resolve(skillName), replaced.resolve(skillName))
            if (skillName in installed) Files.move(staging.resolve(skillName), target.resolve(skillName))
        }
    } finally {
        staging.toFile().deleteRecursively()
    }
    return SkillInstallResult(installed, skipped)
}
