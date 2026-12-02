package dev.rnett.gradle.mcp.tools.skills

import dev.rnett.gradle.mcp.mcp.McpServerComponent
import dev.rnett.gradle.mcp.mcp.ToolCallResult
import dev.rnett.gradle.mcp.tools.ToolNames
import io.github.smiley4.schemakenerator.core.annotations.Description
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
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

        if (args.replaceOld) {
            // Remove existing skills from this repo to ensure clean update
            val authorUrl = "https://github.com/rnett/gradle-mcp"
            targetDir.listFiles { file -> file.isDirectory }?.forEach { skillDir ->
                val skillFile = File(skillDir, "SKILL.md")
                if (skillFile.exists()) {
                    val content = skillFile.readText()
                    if (content.contains("author: $authorUrl") ||
                        content.contains("author: \"$authorUrl\"") ||
                        content.contains("author: '$authorUrl'")
                    ) {
                        skillDir.deleteRecursively()
                    }
                }
            }
        }

        val classLoader = this::class.java.classLoader

        val installedSkills = mutableSetOf<String>()
        val skippedSkills = mutableSetOf<String>()

        classLoader.getResourceAsStream("skills.zip")?.use { zipStream ->
            ZipInputStream(zipStream).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val entryName = entry.name
                        val skillName = entryName.substringBefore("/")

                        val skillDir = File(targetDir, skillName)
                        val exists = skillDir.exists()

                        if (!exists || (installedSkills.contains(skillName) && !skippedSkills.contains(skillName))) {
                            val targetFile = File(targetDir, entryName)
                            targetFile.parentFile.mkdirs()
                            Files.copy(zis, targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                            installedSkills.add(skillName)
                        } else {
                            skippedSkills.add(skillName)
                        }
                    }
                    entry = zis.nextEntry
                }
            }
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
                appendLine("Skipped ${skippedSkills.size} existing skills (use replaceOld=true to replace skills from this server):")
                skippedSkills.sorted().forEach {
                    appendLine("- $it")
                }
            }
        })
    }
    }
}
