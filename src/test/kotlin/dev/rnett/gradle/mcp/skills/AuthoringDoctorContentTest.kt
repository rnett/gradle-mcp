package dev.rnett.gradle.mcp.skills

import dev.rnett.gradle.mcp.findProjectRoot
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

/**
 * Guards the links the doctor in `authoring-gradle-builds` can't work without, which nothing else would notice breaking.
 *
 * `references/best-practices/_index.md` is generated into the packaged skill only, so its absence from the source tree
 * is expected and not asserted here.
 */
class AuthoringDoctorContentTest {

    private val skillDir = findProjectRoot().resolve("src/main/skills/authoring-gradle-builds").toFile()
    private val skillFile = skillDir.resolve("SKILL.md")
    private val doctorReference = skillDir.resolve("references/build-health-assessment.md")

    @Test
    fun `the skill body links the doctor reference`() {
        assertTrue(
            "references/build-health-assessment.md" in skillFile.readText(),
            "SKILL.md must link the doctor reference `references/build-health-assessment.md`"
        )
    }

    @Test
    fun `the doctor reference exists and points at the corpus and gradle_docs`() {
        assertTrue(doctorReference.exists(), "Doctor reference must exist at references/build-health-assessment.md")

        val content = doctorReference.readText()
        assertTrue(
            "best-practices/_index.md" in content,
            "Doctor reference must link the embedded best-practices corpus (`best-practices/_index.md`)"
        )
        assertTrue("gradle_docs" in content, "Doctor reference must name `gradle_docs` as a source")
    }
}
