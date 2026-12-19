package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.LatestStableGradleVersion
import dev.rnett.gradle.mcp.LatestStableGradleVersion.Source

/**
 * The sentence stating the latest stable Gradle version, which ends the server instructions' first line and the first
 * result of each session. It never asserts a fallback value is the live latest.
 */
fun latestGradleVersionSentence(resolution: LatestStableGradleVersion): String = when (resolution.source) {
    Source.FETCHED_LIVE -> "The latest Gradle version is **${resolution.version}**."
    Source.BUNDLED_FALLBACK -> "The latest Gradle version is **${resolution.version}** (this server's bundled Gradle version)."
}
