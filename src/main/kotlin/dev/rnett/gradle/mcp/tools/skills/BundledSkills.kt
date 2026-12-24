package dev.rnett.gradle.mcp.tools.skills

import io.modelcontextprotocol.kotlin.sdk.types.toJson
import kotlinx.serialization.json.JsonObject
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings
import java.io.InputStream
import java.util.zip.ZipInputStream

/** The zip of every skill this server ships, each in a folder named for it. */
internal fun openSkillsZip(): InputStream =
    SkillTools::class.java.classLoader.getResourceAsStream("skills.zip") ?: error("skills.zip resource not found")

/** The files of each shipped skill, by the skill's name and then by path from its folder. */
internal fun readBundledSkills(): Map<String, Map<String, ByteArray>> {
    val skills = sortedMapOf<String, MutableMap<String, ByteArray>>()
    ZipInputStream(openSkillsZip()).use { zis ->
        generateSequence { zis.nextEntry }.filterNot { it.isDirectory }.forEach { entry ->
            val (skill, path) = entry.name.split('/', limit = 2)
            skills.getOrPut(skill) { sortedMapOf() }[path] = zis.readBytes()
        }
    }
    return skills
}

/**
 * A shipped `SKILL.md`'s whole front matter as JSON, with each value's YAML type, since a client rejects a served
 * skill whose listed front matter differs from the file's.
 */
internal fun skillFrontMatter(skillMd: String): JsonObject {
    val yaml = skillMd.lines().drop(1).takeWhile { it != "---" }.joinToString("\n")
    // Not yamlkt, which Ktor brings: it turns a quoted "1.0" into a number and throws on an unquoted URL.
    val frontMatter = Load(LoadSettings.builder().build()).loadFromString(yaml) as Map<*, *>
    return JsonObject(frontMatter.mapKeys { (key, _) -> key.toString() }.toJson())
}
