package dev.rnett.gradle.mcp

import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.fail

/**
 * The ingest check (design/invariants.md, "Shipped skills"): the wrapper's Gradle minor may not be past the last minor the
 * shipped skills were ingested for, [LAST_INGESTED_MINOR]. Renovate's bump to a new minor fails this, so it doesn't merge
 * itself, until an ingest raises the record.
 */
class GradleMinorIngestTest {

    @Test
    fun `the wrapper's Gradle minor has been ingested into the shipped skills`() {
        // The test task's working directory is the project's.
        val properties = File(WRAPPER_PROPERTIES).readText()
        ingestFailure(properties)?.let { fail(it) }
    }

    @Test
    fun `a patch past the record passes`() {
        assertNull(ingestFailure(wrapper("9.9.7"), record = Minor(9, 9)))
    }

    @Test
    fun `a new minor fails, naming the waiting releases and the record`() {
        val message = assertNotNull(ingestFailure(wrapper("9.11.0"), record = Minor(9, 9)))
        assertContains(message, "Gradle 9.11.0")
        assertContains(message, "last ingested for Gradle 9.9")
        assertContains(message, "Gradle 9.10 and 9.11")
        assertContains(message, "LAST_INGESTED_MINOR")
    }

    @Test
    fun `a new major fails`() {
        val message = assertNotNull(ingestFailure(wrapper("10.0.0"), record = Minor(9, 9)))
        assertContains(message, "every release after 9.9 up to 10.0")
    }

    @Test
    fun `a record ahead of the wrapper passes`() {
        assertNull(ingestFailure(wrapper("9.9.3"), record = Minor(9, 10)))
        assertNull(ingestFailure(wrapper("9.9.3"), record = Minor(10, 0)))
    }

    @Test
    fun `a version without a patch part, or an -all distribution, parses`() {
        assertEquals(Minor(8, 14), wrapperMinor(wrapper("8.14")))
        assertEquals(Minor(9, 10), wrapperMinor(wrapper("9.10.1", distribution = "all")))
        assertNotNull(ingestFailure(wrapper("8.14"), record = Minor(8, 13)))
    }

    private data class Minor(val major: Int, val minor: Int) : Comparable<Minor> {
        override fun compareTo(other: Minor) = compareValuesBy(this, other, { it.major }, { it.minor })
        override fun toString() = "$major.$minor"
    }

    private fun wrapper(version: String, distribution: String = "bin") =
        "distributionUrl=https\\://services.gradle.org/distributions/gradle-$version-$distribution.zip\n"

    private fun wrapperVersion(properties: String): String =
        DISTRIBUTION_URL.find(properties)?.groupValues?.get(1)
            ?: fail("Can't find a Gradle release version in the distributionUrl of $WRAPPER_PROPERTIES")

    private fun wrapperMinor(properties: String): Minor =
        wrapperVersion(properties).split('.').let { Minor(it[0].toInt(), it[1].toInt()) }

    /** Why the wrapper in [properties] is waiting for an ingest past [record], or null when it isn't. */
    private fun ingestFailure(properties: String, record: Minor = LAST_INGESTED_MINOR): String? {
        val wrapper = wrapperMinor(properties)
        if (wrapper <= record) return null
        val waiting = if (wrapper.major == record.major) {
            val minors = (record.minor + 1..wrapper.minor).map { "${wrapper.major}.$it" }
            "Gradle " + if (minors.size == 1) minors.single() else minors.dropLast(1).joinToString(", ") + " and " + minors.last()
        } else {
            "every release after $record up to $wrapper"
        }
        return "$WRAPPER_PROPERTIES is on Gradle ${wrapperVersion(properties)}, but the shipped skills (src/main/skills) were " +
                "last ingested for Gradle $record. Waiting for an ingest: $waiting. To ingest, go through each waiting release's release notes and upgrading guide, fix what " +
                "the shipped skills say that's now wrong, bump each changed skill's `metadata.version`, and in the same change raise " +
                "LAST_INGESTED_MINOR in src/test/kotlin/dev/rnett/gradle/mcp/GradleMinorIngestTest.kt to $wrapper. Patch releases " +
                "need no ingest."
    }

    private companion object {
        const val WRAPPER_PROPERTIES = "gradle/wrapper/gradle-wrapper.properties"

        /** The release version in a wrapper's `distributionUrl`; releases before 9.0 have no patch part (`8.14`). */
        val DISTRIBUTION_URL = Regex("""distributionUrl=.*/gradle-(\d+\.\d+(?:\.\d+)?)-(?:bin|all)\.zip""")

        /** The last Gradle minor the shipped skills were ingested for; an ingest raises it in the same change. */
        val LAST_INGESTED_MINOR = Minor(9, 9)
    }
}
