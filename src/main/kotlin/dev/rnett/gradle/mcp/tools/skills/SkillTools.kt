package dev.rnett.gradle.mcp.tools.skills

import dev.rnett.gradle.mcp.mcp.McpServerComponent
import dev.rnett.gradle.mcp.mcp.ToolCallResult
import dev.rnett.gradle.mcp.tools.ToolNames
import io.github.smiley4.schemakenerator.core.annotations.Description
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipInputStream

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

        val (installedSkills, skippedSkills) = this::class.java.classLoader.getResourceAsStream("skills.zip")?.use { zipStream ->
            installSkills(zipStream, targetDir, args.replaceOld)
        } ?: error("skills.zip resource not found")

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
