package dev.rnett.gradle.mcp.tools.skills

internal const val AUTHOR_URL = "https://github.com/rnett/gradle-mcp"

/** The `author` and `version` of a `SKILL.md`'s front-matter `metadata` block, each null when absent. */
internal data class SkillMetadata(val author: String?, val version: String?) {
    /** Whether the author marker names this repository, which is how our installed copies are recognised. */
    val isOurs: Boolean get() = author == AUTHOR_URL
}

private val metadataEntryPattern = Regex("^\\s+([A-Za-z_][A-Za-z0-9_-]*):\\s*(.*)$")

/** Reads [SkillMetadata] from a `SKILL.md`; content without front matter or a `metadata` block yields nulls. */
internal fun readSkillMetadata(skillMd: String): SkillMetadata {
    val lines = skillMd.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    if (lines.firstOrNull()?.trimEnd() != "---") return SkillMetadata(null, null)
    val frontMatter = lines.drop(1).takeWhile { it.trimEnd() != "---" }
    val entries = frontMatter
        .dropWhile { it.trimEnd() != "metadata:" }
        .drop(1)
        .takeWhile { it.isBlank() || it.first().isWhitespace() }
        .mapNotNull { metadataEntryPattern.matchEntire(it) }
        .associate { it.groupValues[1] to unquote(it.groupValues[2].trim()) }
    return SkillMetadata(entries["author"], entries["version"])
}

private fun unquote(value: String): String =
    if (value.length >= 2 && (value.first() == '"' || value.first() == '\'') && value.last() == value.first()) {
        value.substring(1, value.length - 1)
    } else {
        value
    }

/** A version's numeric parts, or null when it has a part that isn't a number. */
internal fun parseSkillVersion(version: String): List<Int>? =
    version.split('.').map { it.toIntOrNull() ?: return null }

/** Whether an installed copy's [installed] version is below [shipped], compared part by part; no version counts as older. */
internal fun isOlderThan(installed: String?, shipped: List<Int>): Boolean {
    val parts = installed?.let(::parseSkillVersion) ?: return true
    for (i in 0 until maxOf(parts.size, shipped.size)) {
        val a = parts.getOrElse(i) { 0 }
        val b = shipped.getOrElse(i) { 0 }
        if (a != b) return a < b
    }
    return false
}
