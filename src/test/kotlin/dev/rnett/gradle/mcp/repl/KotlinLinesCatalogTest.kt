package dev.rnett.gradle.mcp.repl

import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.fail

/**
 * The line check (design/invariants.md, "Project runtime"): every Kotlin line from the REPL's floor up to the one before the
 * catalog's `kotlin` has a version of its own in the catalog, which the REPL tests run on. Renovate moving `kotlin` to a new
 * line fails this until the line it left is added.
 */
class KotlinLinesCatalogTest {

    @Test
    fun `every supported Kotlin line below the catalog's has a version of its own`() {
        // The test task's working directory is the project's, and the catalog is one of its inputs.
        val missing = missingKotlinLines(File("gradle/libs.versions.toml").readText())
        if (missing.isNotEmpty()) fail(missingLinesMessage(missing))
    }

    @Test
    fun `a catalog whose Kotlin moved past a line without a version of its own names that line`() {
        val catalog = """
            [versions]
            kotlin = "2.6.0"
            kotlinLine22 = "2.2.21"
            kotlinLine23 = "2.3.21"
            kotlinLine24 = "2.4.21"
            ktor = "3.6.2"
        """.trimIndent()
        assertEquals(listOf("2.5"), missingKotlinLines(catalog))
    }

    @Test
    fun `a catalog with every line below its Kotlin passes`() {
        val catalog = """
            kotlin = "2.6.0"
            kotlinLine22 = "2.2.21"
            kotlinLine23 = "2.3.21"
            kotlinLine24 = "2.4.21"
            kotlinLine25 = "2.5.20"
        """.trimIndent()
        assertEquals(emptyList(), missingKotlinLines(catalog))
    }

    @Test
    fun `a catalog whose Kotlin moved to a new major needs the old major's last line recorded`() {
        val catalog = """
            kotlin = "3.1.0"
            kotlinLine24 = "2.4.21"
            kotlinLine25 = "2.5.20"
        """.trimIndent()
        val error = assertFailsWith<AssertionError> { missingKotlinLines(catalog) }
        assertContains(error.message.orEmpty(), "Kotlin 2's last line")

        assertEquals(listOf("2.6", "3.0"), missingKotlinLines(catalog, lastMinors = mapOf(2 to 6)))
    }

    private data class Line(val major: Int, val minor: Int) {
        override fun toString() = "$major.$minor"
    }

    private fun lineOf(version: String): Line = version.split('.').let { Line(it[0].toInt(), it[1].toInt()) }

    /**
     * The lines from the floor, the oldest `kotlinLine` version, up to the one before `kotlin`'s, that no `kotlinLine` version
     * is on. A major's last minor isn't known until Kotlin moves past it, so each major below `kotlin`'s needs its last minor
     * in [lastMinors]; one that lacks it fails the check.
     */
    private fun missingKotlinLines(catalog: String, lastMinors: Map<Int, Int> = LAST_MINORS): List<String> {
        val versions = Regex("""^\s*(kotlin(?:Line\w+)?)\s*=\s*"([^"]+)"""", RegexOption.MULTILINE).findAll(catalog)
            .map { it.groupValues[1] to it.groupValues[2] }
            .toList()
        val catalogLine = lineOf(versions.single { it.first == "kotlin" }.second)
        val testedLines = versions.filter { it.first != "kotlin" }.map { lineOf(it.second) }.toSet()
        val floor = testedLines.minWith(compareBy({ it.major }, { it.minor }))
        return (floor.major..catalogLine.major).flatMap { major ->
            val first = if (major == floor.major) floor.minor else 0
            val last = if (major == catalogLine.major) catalogLine.minor - 1 else lastMinors[major] ?: fail(
                "The catalog's `kotlin` is on Kotlin ${catalogLine.major}, so Kotlin $major's last line is now known: add it to " +
                        "LAST_MINORS in KotlinLinesCatalogTest, and a version of its own to the catalog if it has none."
            )
            (first..last).map { Line(major, it) }
        }
            .filter { it !in testedLines }
            .map { it.toString() }
    }

    private companion object {
        /** Each Kotlin major's last minor, recorded once the catalog's `kotlin` moves to the next major. */
        val LAST_MINORS = emptyMap<Int, Int>()
    }

    private fun missingLinesMessage(missing: List<String>): String = missing.joinToString("\n\n") { line ->
        val name = line.replace(".", "")
        "Kotlin $line is still supported by the REPL, but no REPL test runs on it: the catalog's `kotlin` has moved past it and " +
                "gradle/libs.versions.toml has no version of its own for it. Add `kotlinLine$name` at $line's newest patch, with a " +
                "`kotlin-stdlib-line$name` library entry like the other lines' (the Renovate rules for kotlin-stdlib keep it to patches), " +
                "a `KOTLIN_${line.replace('.', '_')}_VERSION` field beside the others in build.gradle.kts, and a " +
                "`KotlinLineReplIntegrationTest` subclass with Compose and serialization versions that suit Kotlin $line."
    }
}
