package dev.rnett.gradle.mcp.repl

import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.fail

/**
 * The line check (design/invariants.md, "Project runtime"): every Kotlin feature release (x.y.0 or x.y.20) from the REPL's
 * floor up to the one before the catalog's `kotlin` has a version of its own in the catalog, and each such line has a
 * `KotlinLineReplIntegrationTest` subclass that runs on it, and each line's version is in the feature release its key names.
 * Renovate moving `kotlin` to a new feature release fails this until the release it left is added.
 */
class KotlinLinesCatalogTest {

    @Test
    fun `every supported Kotlin feature release below the catalog's has a version of its own and a test class`() {
        // The test task's working directory is the project's, and the catalog and integration tests are among its inputs.
        val catalog = File("gradle/libs.versions.toml").readText()
        val testSources = File("src/integrationTest/kotlin").walk().filter { it.extension == "kt" }.joinToString("\n") { it.readText() }

        val misplaced = linesOutsideTheirRelease(catalog)
        if (misplaced.isNotEmpty()) fail(misplacedLinesMessage(misplaced))
        val missing = missingReleases(catalog)
        if (missing.isNotEmpty()) fail(missingReleasesMessage(missing))
        val untested = linesWithoutTestClass(catalog, testSources)
        if (untested.isNotEmpty()) fail(untestedLinesMessage(untested))
    }

    @Test
    fun `a catalog whose Kotlin moved to a tooling release needs a line for the language release it left`() {
        val catalog = """
            [versions]
            kotlin = "2.5.20"
            kotlinLine24r0 = "2.4.10"
            kotlinLine24r20 = "2.4.21"
            ktor = "3.6.2"
        """.trimIndent()
        assertEquals(listOf("2.5.0"), missingReleases(catalog))
        assertEquals(emptyList(), missingReleases("$catalog\nkotlinLine25r0 = \"2.5.0\""))
    }

    @Test
    fun `a catalog whose Kotlin moved to a bug-fix release needs no new line`() {
        val catalog = """
            kotlin = "2.5.21"
            kotlinLine24r0 = "2.4.10"
            kotlinLine24r20 = "2.4.21"
            kotlinLine25r0 = "2.5.10"
        """.trimIndent()
        assertEquals(emptyList(), missingReleases(catalog))
    }

    @Test
    fun `a catalog whose Kotlin moved to a new minor needs both releases of the minor it left`() {
        val catalog = """
            kotlin = "2.6.0"
            kotlinLine24r0 = "2.4.10"
            kotlinLine24r20 = "2.4.21"
        """.trimIndent()
        assertEquals(listOf("2.5.0", "2.5.20"), missingReleases(catalog))
    }

    @Test
    fun `a catalog whose Kotlin moved to a new major needs the old major's last minor recorded`() {
        val catalog = """
            kotlin = "3.1.0"
            kotlinLine25r0 = "2.5.10"
            kotlinLine25r20 = "2.5.21"
        """.trimIndent()
        val error = assertFailsWith<AssertionError> { missingReleases(catalog) }
        assertContains(error.message.orEmpty(), "Kotlin 2's last minor")

        assertEquals(listOf("2.6.0", "2.6.20", "3.0.0", "3.0.20"), missingReleases(catalog, lastMinors = mapOf(2 to 6)))
    }

    @Test
    fun `a line whose version leaves the feature release it names fails, the floor's included`() {
        // The floor is the oldest line's release, so the missing-release check alone can't see the floor's line move up.
        val catalog = """
            kotlin = "2.5.0"
            kotlinLine22r0 = "2.2.21"
            kotlinLine22r20 = "2.2.21"
            kotlinLine23r0 = "2.3.21"
            kotlinLine23r20 = "2.3.21"
        """.trimIndent()
        assertEquals(listOf("kotlinLine22r0" to "2.2.21", "kotlinLine23r0" to "2.3.21"), linesOutsideTheirRelease(catalog))
        assertEquals(emptyList(), linesOutsideTheirRelease("kotlin = \"2.5.0\"\nkotlinLine22r0 = \"2.2.10\"\nkotlinLine22r20 = \"2.2.20\""))
    }

    @Test
    fun `a line is tested only by a KotlinLineReplIntegrationTest subclass on its own field`() {
        val catalog = """
            kotlin = "2.5.0"
            kotlinLine22r0 = "2.2.10"
            kotlinLine22r20 = "2.2.21"
        """.trimIndent()
        val testSources = """
            class Kotlin220ReplIntegrationTest : KotlinLineReplIntegrationTest(TestFixturesBuildConfig.KOTLIN_2_2_0_VERSION, composeVersion = "1.9.3", serializationVersion = "1.9.0")
            class FloorLineReplIntegrationTest : BaseReplIntegrationTest() {
                private val firstFloorRelease = TestFixturesBuildConfig.KOTLIN_2_2_20_VERSION
            }
        """.trimIndent()
        assertEquals(listOf("2.2.20"), linesWithoutTestClass(catalog, testSources))

        val withTest = testSources + "\nclass Kotlin22ReplIntegrationTest : KotlinLineReplIntegrationTest(\n    TestFixturesBuildConfig.KOTLIN_2_2_20_VERSION,\n    composeVersion = \"1.9.3\"\n)"
        assertEquals(emptyList(), linesWithoutTestClass(catalog, withTest))
    }

    /** A Kotlin feature release: a language release when [patch] is 0, a tooling release when it's 20. */
    private data class Release(val major: Int, val minor: Int, val patch: Int) : Comparable<Release> {
        override fun compareTo(other: Release) = compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })
        override fun toString() = "$major.$minor.$patch"

        /** The `TestFixturesBuildConfig` field holding this release's line. */
        val field get() = "KOTLIN_${major}_${minor}_${patch}_VERSION"
    }

    /** The feature release [version] belongs to: its bug-fix releases are x.y.1x for the language release and x.y.2x on for the tooling one. */
    private fun releaseOf(version: String): Release =
        version.split('.').let { Release(it[0].toInt(), it[1].toInt(), if (it[2].toInt() < 20) 0 else 20) }

    private fun catalogVersions(catalog: String): List<Pair<String, String>> =
        Regex("""^\s*(kotlin(?:Line\w+)?)\s*=\s*"([^"]+)"""", RegexOption.MULTILINE).findAll(catalog)
            .map { it.groupValues[1] to it.groupValues[2] }
            .toList()

    private fun lineReleases(catalog: String): Set<Release> =
        catalogVersions(catalog).filter { it.first != "kotlin" }.map { releaseOf(it.second) }.toSet()

    /** The `kotlinLine` keys, with their versions, whose version isn't in the feature release the key is named for. */
    private fun linesOutsideTheirRelease(catalog: String): List<Pair<String, String>> =
        catalogVersions(catalog).filter { (key, version) -> key != "kotlin" && keyOf(releaseOf(version).toString()) != key }

    /**
     * The feature releases from the floor, the oldest `kotlinLine` version's, up to the one before `kotlin`'s, that no
     * `kotlinLine` version is on. A major's last minor isn't known until Kotlin moves past it, so each major below `kotlin`'s
     * needs its last minor in [lastMinors]; one that lacks it fails the check.
     */
    private fun missingReleases(catalog: String, lastMinors: Map<Int, Int> = LAST_MINORS): List<String> {
        val catalogRelease = releaseOf(catalogVersions(catalog).single { it.first == "kotlin" }.second)
        val tested = lineReleases(catalog)
        val floor = tested.min()
        return (floor.major..catalogRelease.major).flatMap { major ->
            val first = if (major == floor.major) floor.minor else 0
            val last = if (major == catalogRelease.major) catalogRelease.minor else lastMinors[major] ?: fail(
                "The catalog's `kotlin` is on Kotlin ${catalogRelease.major}, so Kotlin $major's last minor is now known: add it to " +
                        "LAST_MINORS in KotlinLinesCatalogTest, and versions of their own to the catalog for its releases if they have none."
            )
            (first..last).flatMap { minor -> listOf(Release(major, minor, 0), Release(major, minor, 20)) }
        }
            .filter { it >= floor && it < catalogRelease && it !in tested }
            .map { it.toString() }
    }

    /**
     * The `kotlinLine` releases with no `KotlinLineReplIntegrationTest` subclass whose Kotlin version is the release's field.
     * Only a class declaration counts, since other tests read the same fields.
     */
    private fun linesWithoutTestClass(catalog: String, testSources: String): List<String> {
        val testedFields = Regex("""class\s+\w+\s*:\s*KotlinLineReplIntegrationTest\(\s*TestFixturesBuildConfig\.(\w+)""")
            .findAll(testSources)
            .map { it.groupValues[1] }
            .toSet()
        return lineReleases(catalog).sorted().filter { it.field !in testedFields }.map { it.toString() }
    }

    private companion object {
        /** Each Kotlin major's last minor, recorded once the catalog's `kotlin` moves to the next major. */
        val LAST_MINORS = emptyMap<Int, Int>()
    }

    private fun keyOf(release: String) = release.split('.').let { (major, minor, patch) -> "kotlinLine$major${minor}r$patch" }

    private fun fieldOf(release: String) = "KOTLIN_${release.replace('.', '_')}_VERSION"

    private fun misplacedLinesMessage(misplaced: List<Pair<String, String>>): String = misplaced.joinToString("\n\n") { (key, version) ->
        "gradle/libs.versions.toml's `$key` is $version, which is outside the feature release the key is named for, so that " +
                "release has no REPL test left. Set it back to its release's newest bug-fix release (x.y.0 to x.y.1x for a language " +
                "release, x.y.20 on for a tooling release); a newer feature release takes a line of its own."
    }

    private fun missingReleasesMessage(missing: List<String>): String = missing.joinToString("\n\n") { release ->
        val key = keyOf(release)
        "Kotlin $release is still supported by the REPL, but no REPL test runs on it: the catalog's `kotlin` has moved past it and " +
                "gradle/libs.versions.toml has no version of its own for it. Add `$key` at $release's newest bug-fix release, with a " +
                "`kotlin-stdlib-${key.removePrefix("kotlin").replaceFirstChar { it.lowercase() }}` library entry like the other lines' " +
                "(the Renovate rules for kotlin-stdlib keep it inside its feature release), a `${fieldOf(release)}` field beside the " +
                "others in build.gradle.kts, and a `KotlinLineReplIntegrationTest` subclass on that field with Compose and serialization " +
                "versions that suit Kotlin $release."
    }

    private fun untestedLinesMessage(untested: List<String>): String = untested.joinToString("\n\n") { release ->
        "The catalog has a line for Kotlin $release, but no REPL test runs on it: add a `KotlinLineReplIntegrationTest` subclass " +
                "whose Kotlin version is `TestFixturesBuildConfig.${fieldOf(release)}` (a field beside the others in build.gradle.kts), " +
                "with Compose and serialization versions that suit Kotlin $release."
    }
}
