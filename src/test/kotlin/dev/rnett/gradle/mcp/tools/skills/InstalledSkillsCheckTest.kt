package dev.rnett.gradle.mcp.tools.skills

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InstalledSkillsCheckTest {

    @TempDir
    lateinit var home: Path

    @TempDir
    lateinit var project: Path

    private val shipped = mapOf("using-gradle" to listOf(1, 6, 0), "authoring-gradle-builds" to listOf(1, 2, 0))

    private val ifServed =
        "If your skill list also has these skills from this server, such as `gradle:using-gradle`, don't update the copies yet. " +
            "Ask the developer whether to update them or delete them, and say that another agent reading the same directory, scripted runs, " +
            "or sessions that don't load the server's skills may still use them. " +
            "To delete them, remove the skill folders there whose `SKILL.md` names https://github.com/rnett/gradle-mcp as its author, and no others."

    private fun check(envProjectRoot: String? = null) = InstalledSkillsCheck(home, envProjectRoot) { shipped }

    private fun install(dir: Path, skill: String, version: String?, ours: Boolean = true) {
        val skillDir = dir.resolve(skill).createDirectories()
        val metadata = buildString {
            if (ours) append("  author: https://github.com/rnett/gradle-mcp\n")
            if (version != null) append("  version: \"$version\"\n")
        }
        skillDir.resolve("SKILL.md").writeText("---\nname: $skill\ndescription: d\nmetadata:\n$metadata---\n\nBody\n")
    }

    private fun args(projectRoot: Path) = JsonObject(mapOf("projectRoot" to JsonPrimitive(projectRoot.toString())))

    private fun normalized(path: Path) = path.toAbsolutePath().normalize().toString()

    private fun updateLine(dir: Path) =
        "The Gradle skills installed in ${normalized(dir)} are older than this server's. `install_gradle_skills` with directory ${normalized(dir)} updates them."

    @Test
    fun `an older copy is reported with its directory`() {
        val dir = home.resolve(".claude/skills")
        install(dir, "using-gradle", "1.5.0")
        install(dir, "authoring-gradle-builds", "1.2.0")

        assertEquals("${updateLine(dir)}\n$ifServed", check().note("s1", null))
    }

    @Test
    fun `the passage about the server's skills comes once after every older directory`() {
        val claude = home.resolve(".claude/skills")
        val agents = home.resolve(".agents/skills")
        install(claude, "using-gradle", "1.5.0")
        install(agents, "using-gradle", "1.5.0")

        assertEquals("${updateLine(claude)}\n${updateLine(agents)}\n$ifServed", check().note("s1", null))
    }

    @Test
    fun `a copy with no version counts as older`() {
        install(home.resolve(".agents/skills"), "using-gradle", null)

        assertTrue(check().note("s1", null)!!.contains(normalized(home.resolve(".agents/skills"))))
    }

    @Test
    fun `equal and newer copies are not reported`() {
        install(home.resolve(".claude/skills"), "using-gradle", "1.7.0")
        install(home.resolve(".claude/skills"), "authoring-gradle-builds", "1.10.0")
        install(home.resolve(".agents/skills"), "using-gradle", "2.0")

        assertNull(check().note("s1", null))
    }

    @Test
    fun `a skill only one side has is not reported`() {
        install(home.resolve(".claude/skills"), "a-skill-that-no-longer-ships", "0.1.0")

        assertNull(check().note("s1", null))
    }

    @Test
    fun `a developer's own skill under one of our names is not reported`() {
        install(home.resolve(".claude/skills"), "using-gradle", "1.0.0", ours = false)

        assertNull(check().note("s1", null))
    }

    @Test
    fun `missing directories are not reported`() {
        assertNull(check().note("s1", args(project.resolve("missing"))))
    }

    @Test
    fun `project directories come from the projectRoot argument over the environment`() {
        val other = project.resolve("other").createDirectories()
        install(project.resolve(".agents/skills"), "using-gradle", "1.5.0")
        install(other.resolve(".pi/skills"), "using-gradle", "1.5.0")

        val fromArgument = check(envProjectRoot = other.toString()).note("s1", args(project))!!
        assertTrue(fromArgument.contains(normalized(project.resolve(".agents/skills"))))
        assertFalse(fromArgument.contains(normalized(other)))

        val fromEnvironment = check(envProjectRoot = other.toString()).note("s1", null)!!
        assertTrue(fromEnvironment.contains(normalized(other.resolve(".pi/skills"))))
    }

    @Test
    fun `a directory is reported once a session and again in another session`() {
        val dir = home.resolve(".config/opencode/skills")
        install(dir, "using-gradle", "1.5.0")
        val check = check()

        assertTrue(check.note("s1", null) != null)
        assertNull(check.note("s1", null))
        assertTrue(check.note("s2", null) != null)
    }

    @Test
    fun `a directory found up to date isn't looked at again in the session`() {
        val dir = home.resolve(".claude/skills")
        install(dir, "using-gradle", "1.7.0")
        val check = check()

        assertNull(check.note("s1", null))
        install(dir, "using-gradle", "1.5.0")
        assertNull(check.note("s1", null))
    }

    @Test
    fun `the metadata reader takes each quoting of the author and version`() {
        listOf("https://github.com/rnett/gradle-mcp", "\"https://github.com/rnett/gradle-mcp\"", "'https://github.com/rnett/gradle-mcp'").forEach { author ->
            val metadata = readSkillMetadata("---\nname: x\nmetadata:\n  author: $author\n  version: '1.2.3'\n---\nversion: 9.9.9\n")
            assertTrue(metadata.isOurs, author)
            assertEquals("1.2.3", metadata.version)
        }
        assertFalse(readSkillMetadata("author: https://github.com/rnett/gradle-mcp").isOurs)
    }

    @Test
    fun `the shipped versions are read from the bundled skills zip`() {
        val bundled = InstalledSkillsCheck(home, null)
        install(home.resolve(".claude/skills"), "using-gradle", "0.0.1")

        assertTrue(bundled.note("s1", null) != null, "An old copy of a shipped skill should be reported against the bundled versions")
    }
}
