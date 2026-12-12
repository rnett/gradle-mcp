package dev.rnett.gradle.mcp.tools.skills

import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import dev.rnett.gradle.mcp.tools.ToolNames
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SkillToolsTest : BaseMcpServerTest() {

    private val expectedInventory = setOf(
        "using-gradle",
        "authoring-gradle-builds",
        "interacting-with-project-runtime",
        "verifying-compose-ui",
        "advanced-gradle-dependencies"
    )

    @Test
    fun `install_gradle_skills installs skills to directory`() = runTest {
        val targetDir = tempDir.resolve("installed_skills").toFile()
        val args = mapOf("directory" to JsonPrimitive(targetDir.absolutePath))

        val call = server.client.callTool(ToolNames.INSTALL_GRADLE_SKILLS, args)

        val text = call!!.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        assertTrue(call.isError != true, "Call should not be an error, but was: $text")
        assertTrue(text.contains("Successfully installed"), "Output should contain success message")
        assertTrue(text.contains("- using-gradle"), "Output should list installed skills")

        // Verify files exist — exact five-name inventory
        val skills = listOf(
            "using-gradle",
            "authoring-gradle-builds",
            "interacting-with-project-runtime",
            "verifying-compose-ui",
            "advanced-gradle-dependencies"
        )

        skills.forEach { skillName ->
            val skillDir = File(targetDir, skillName)
            assertTrue(skillDir.exists(), "Skill directory $skillName should exist")
            assertTrue(File(skillDir, "SKILL.md").exists(), "SKILL.md should exist in $skillName")
        }

        // Installed directory set must exactly equal the five-name inventory
        val installedDirs = targetDir.listFiles { file -> file.isDirectory }!!.map { it.name }.toSet()
        assertEquals(expectedInventory, installedDirs, "Installed skills must exactly equal the five-name inventory")

        // Verify some references
        assertTrue(File(targetDir, "using-gradle/references/running-builds.md").exists())
        assertTrue(File(targetDir, "using-gradle/references/troubleshooting.md").exists())
        assertTrue(File(targetDir, "authoring-gradle-builds/references/dependencies-and-catalogs.md").exists())
        assertTrue(File(targetDir, "using-gradle/references/included-builds.md").exists())
        assertTrue(File(targetDir, "authoring-gradle-builds/references/composite-builds.md").exists())
        // Phase-1 references of the advanced-gradle-dependencies skill
        assertTrue(File(targetDir, "advanced-gradle-dependencies/references/variant-resolution-diagnostics.md").exists())
        assertTrue(File(targetDir, "advanced-gradle-dependencies/references/dependency-verification.md").exists())
        assertTrue(File(targetDir, "advanced-gradle-dependencies/references/component-metadata-rules.md").exists())
        assertTrue(File(targetDir, "advanced-gradle-dependencies/references/substitution-and-composites.md").exists())
        // Phase-2 references of the advanced-gradle-dependencies skill
        assertTrue(File(targetDir, "advanced-gradle-dependencies/references/feature-variants-and-capabilities.md").exists())
        assertTrue(File(targetDir, "advanced-gradle-dependencies/references/dependency-locking-deep-dive.md").exists())
        assertTrue(File(targetDir, "advanced-gradle-dependencies/references/advanced-version-catalogs.md").exists())
        assertTrue(File(targetDir, "advanced-gradle-dependencies/references/repository-governance.md").exists())
        assertTrue(File(targetDir, "advanced-gradle-dependencies/references/resolution-mechanics.md").exists())
    }

    @Test
    fun `skills zip contains exactly the five-name inventory`() {
        val zipEntries = mutableSetOf<String>()
        var hasIncludedBuildsRef = false
        var hasCompositeBuildsRef = false
        javaClass.classLoader.getResourceAsStream("skills.zip")!!.use { stream ->
            ZipInputStream(stream).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        zipEntries.add(entry.name.substringBefore("/"))
                        if (entry.name == "using-gradle/references/included-builds.md") {
                            hasIncludedBuildsRef = true
                        }
                        if (entry.name == "authoring-gradle-builds/references/composite-builds.md") {
                            hasCompositeBuildsRef = true
                        }
                    }
                    entry = zis.nextEntry
                }
            }
        }

        assertEquals(expectedInventory, zipEntries, "skills.zip entries must exactly equal the five-name inventory")
        assertTrue(
            hasIncludedBuildsRef,
            "skills.zip must contain using-gradle/references/included-builds.md"
        )
        assertTrue(
            hasCompositeBuildsRef,
            "skills.zip must contain authoring-gradle-builds/references/composite-builds.md"
        )
    }

    @Test
    fun `install_gradle_skills skips existing skills by default if NOT authored by this server`() = runTest {
        val targetDir = tempDir.resolve("skip_test").toFile()
        targetDir.mkdirs()

        val skillDir = File(targetDir, "using-gradle")
        skillDir.mkdirs()
        val skillFile = File(skillDir, "SKILL.md")
        skillFile.writeText("EXISTING CONTENT FROM OTHER AUTHOR")

        val args = mapOf("directory" to JsonPrimitive(targetDir.absolutePath))
        val call = server.client.callTool(ToolNames.INSTALL_GRADLE_SKILLS, args)

        val text = call!!.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        assertTrue(text.contains("Skipped 1 existing skills this server didn't install"), "Output should say why the skill was skipped: $text")
        assertTrue(!text.contains("replaceOld"), "Output shouldn't suggest replaceOld, which was already true: $text")
        assertTrue(text.contains("- using-gradle"), "Should skip using-gradle")

        assertTrue(skillFile.exists())
        assertTrue(skillFile.readText() == "EXISTING CONTENT FROM OTHER AUTHOR", "Content should not be overwritten")
    }

    @Test
    fun `install_gradle_skills replaces existing skills by default if authored by this server`() = runTest {
        listOf(
            "bare" to "https://github.com/rnett/gradle-mcp",
            "double-quoted" to "\"https://github.com/rnett/gradle-mcp\"",
            "single-quoted" to "'https://github.com/rnett/gradle-mcp'",
        ).forEach { (form, author) ->
            val targetDir = tempDir.resolve("replace_test_$form").toFile()
            val skillDir = File(targetDir, "using-gradle")
            skillDir.mkdirs()
            val skillFile = File(skillDir, "SKILL.md")
            val oldContent = skillMd(author)
            skillFile.writeText(oldContent)

            val args = mapOf("directory" to JsonPrimitive(targetDir.absolutePath))
            val call = server.client.callTool(ToolNames.INSTALL_GRADLE_SKILLS, args)

            val text = call!!.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
            assertTrue(text.contains("Successfully installed"), "Output should mention installed skills ($form)")
            assertTrue(text.contains("- using-gradle"), "Should install using-gradle ($form)")
            assertTrue(!text.contains("Skipped"), "Should skip nothing ($form): $text")

            assertTrue(skillFile.exists())
            assertTrue(skillFile.readText() != oldContent, "Content should be overwritten ($form)")
        }
    }

    @Test
    fun `a failure partway through an install leaves the old copies in place`() {
        val targetDir = tempDir.resolve("failed_install_test").toFile()
        val oldContent = skillMd() + "OLD COPY"
        expectedInventory.forEach { skillName ->
            File(targetDir, skillName).mkdirs()
            File(targetDir, "$skillName/SKILL.md").writeText(oldContent)
        }

        val zipBytes = javaClass.classLoader.getResourceAsStream("skills.zip")!!.use { it.readBytes() }
        val failingStream = object : InputStream() {
            private val delegate = ByteArrayInputStream(zipBytes)
            private var read = 0

            override fun read(): Int {
                if (read++ >= zipBytes.size / 2) throw IOException("simulated write failure")
                return delegate.read()
            }
        }

        assertFailsWith<IOException> { installSkills(failingStream, targetDir, replaceOld = true) }

        expectedInventory.forEach { skillName ->
            assertEquals(oldContent, File(targetDir, "$skillName/SKILL.md").readText(), "$skillName should keep its old copy")
        }
        assertEquals(expectedInventory, targetDir.list()!!.toSet(), "No staging directory should be left behind")
    }

    @Test
    fun `install_gradle_skills skips everything with replaceOld=false`() = runTest {
        val targetDir = tempDir.resolve("no_replace_test").toFile()
        targetDir.mkdirs()

        val skillDir = File(targetDir, "using-gradle")
        skillDir.mkdirs()
        val skillFile = File(skillDir, "SKILL.md")
        val oldContent = skillMd()
        skillFile.writeText(oldContent)

        val args = mapOf(
            "directory" to JsonPrimitive(targetDir.absolutePath),
            "replaceOld" to JsonPrimitive(false)
        )
        val call = server.client.callTool(ToolNames.INSTALL_GRADLE_SKILLS, args)

        val text = call!!.content.filterIsInstance<TextContent>().joinToString { it.text ?: "" }
        assertTrue(text.contains("Skipped"), "Output should mention skipped skills")
        assertTrue(text.contains("use replaceOld=true"), "Output should suggest replaceOld=true when it was false")
        assertTrue(text.contains("- using-gradle"), "Should skip using-gradle")

        assertTrue(skillFile.exists())
        assertTrue(skillFile.readText() == oldContent, "Content should not be overwritten")
    }

    private fun skillMd(author: String = "https://github.com/rnett/gradle-mcp") =
        "---\nname: using-gradle\ndescription: An old copy.\nmetadata:\n  author: $author\n  version: \"1.0.0\"\n---\n\n"
}
