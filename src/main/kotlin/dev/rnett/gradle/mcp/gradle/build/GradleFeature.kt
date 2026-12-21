package dev.rnett.gradle.mcp.gradle.build

/**
 * What a build's views rest on that Gradle reports only from release [since] on (`design/research/gradle-builds.md`).
 */
enum class GradleFeature(val since: String, val what: String) {
    // The Problems API dates from 8.4, but 8.4 and 8.5 send problem details this server's Tooling API client can't decode and drops.
    PROBLEMS("8.6", "problems this server can read"),
    BUILD_PHASES("7.6", "build phases"),
    TEST_OUTPUT("6.0", "a test's own output"),
    TASK_ORIGIN("5.1", "which plugin registered a task"),
}

/** A line saying this build's Gradle doesn't report [feature], or null when it does or its version isn't known. */
fun Build.notReportedNote(feature: GradleFeature): String? {
    val version = gradleVersion ?: return null
    if (compareGradleVersions(version, feature.since) >= 0) return null
    return "Gradle $version doesn't report ${feature.what}; Gradle ${feature.since} is the first that does."
}

/** Compares release numbers only, so a release candidate or milestone counts as its release. */
private fun compareGradleVersions(a: String, b: String): Int {
    fun parts(version: String) = version.substringBefore('-').split('.').map { it.toInt() }
    val left = parts(a)
    val right = parts(b)
    for (i in 0 until maxOf(left.size, right.size)) {
        val compared = left.getOrElse(i) { 0 }.compareTo(right.getOrElse(i) { 0 })
        if (compared != 0) return compared
    }
    return 0
}
