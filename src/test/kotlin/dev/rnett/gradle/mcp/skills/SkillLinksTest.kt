package dev.rnett.gradle.mcp.skills

import dev.rnett.gradle.mcp.findProjectRoot
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SkillLinksTest {

    private val skillsDir = findProjectRoot().resolve("src/main/skills").toFile()

    private val linkTarget = Regex("""]\(([^)\s]+)\)""")

    /** A client that loads a skill from the server may read only that skill's own files. */
    @Test
    fun `every relative link points at a file inside its own skill's folder`() {
        val links = skillsDir.listFiles { file -> file.isDirectory }!!.flatMap { skill ->
            skill.walkTopDown().filter { it.extension == "md" }.flatMap { file ->
                linkTarget.findAll(file.readText())
                    .map { it.groupValues[1].substringBefore('#') }
                    .filter { it.isNotEmpty() && "://" !in it }
                    .map { Triple(skill, file, it) }
            }
        }
        assertTrue(links.isNotEmpty(), "No links found in $skillsDir")

        val broken = links.filterNot { (skill, file, link) ->
            val target = file.parentFile.resolve(link).normalize()
            target.startsWith(skill) && target.isFile
        }.map { (_, file, link) -> "${file.relativeTo(skillsDir)}: $link" }

        assertEquals(emptyList(), broken, "Links that leave their skill's folder or point at no file")
    }
}
