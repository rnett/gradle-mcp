package dev.rnett.gradle.mcp.tools.skills

import dev.rnett.gradle.mcp.UpdateSkills
import dev.rnett.gradle.mcp.findProjectRoot
import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import io.modelcontextprotocol.kotlin.sdk.ExperimentalMcpApi
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.ClientOptions
import io.modelcontextprotocol.kotlin.sdk.client.VersionNegotiationMode
import io.modelcontextprotocol.kotlin.sdk.testing.ChannelTransport
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ReadResourceRequest
import io.modelcontextprotocol.kotlin.sdk.types.ReadResourceRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.SkillResources
import io.modelcontextprotocol.kotlin.sdk.types.TextResourceContents
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Test
import java.security.MessageDigest
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.walk
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalMcpApi::class)
class ServedSkillsTest : BaseMcpServerTest() {

    private val skillsDir = findProjectRoot().resolve("src/main/skills")

    @Test
    fun `every skill is served whole over the initialize handshake`() =
        assertServesEverySkill(VersionNegotiationMode.Legacy)

    @Test
    fun `every skill is served whole over 2026-07-28`() =
        assertServesEverySkill(VersionNegotiationMode.Pin("2026-07-28"))

    private fun assertServesEverySkill(versionNegotiation: VersionNegotiationMode) = runTest(timeout = 60.seconds) {
        val client = Client(Implementation("skills-client", "1.0"), ClientOptions(versionNegotiation = versionNegotiation))
        val transports = ChannelTransport.createLinkedPair()
        val sessionClosed = CompletableDeferred<Unit>()

        withContext(Dispatchers.Default) {
            server.server.createSession(transports.serverTransport).onClose { sessionClosed.complete(Unit) }
            client.connect(transports.clientTransport)
            try {
                val skills = client.listSkills().skills.associateBy { it.uri }
                assertEquals(UpdateSkills.DESCRIPTIONS.keys.map { "skill://$it/SKILL.md" }.toSet(), skills.keys)

                UpdateSkills.DESCRIPTIONS.forEach { (name, description) ->
                    val skill = skills.getValue("skill://$name/SKILL.md")
                    val dir = skillsDir.resolve(name)
                    assertEquals(expectedFrontMatter(name, description), skill.frontmatter)

                    val sources = dir.walk().associateBy { "skill://$name/${it.relativeTo(dir).invariantSeparatorsPathString}" }
                    val manifest = (skill.resources as SkillResources.Manifest).files
                    assertEquals(sources.keys, manifest.map { it.uri }.toSet())
                    manifest.forEach { file ->
                        val source = sources.getValue(file.uri)
                        val read = client.readResource(ReadResourceRequest(ReadResourceRequestParams(file.uri))).contents.single()
                        assertEquals(source.readText(), (read as TextResourceContents).text, file.uri)
                        assertEquals("sha256:${sha256(source.readBytes())}", file.digest, file.uri)
                    }
                }
            } finally {
                client.close()
                // The client's close ends the server's transport too, and the SDK throws if the fixture closes it at the same moment.
                withTimeout(10.seconds) { sessionClosed.await() }
            }
        }
    }

    /** Every field a shipped `SKILL.md` has, read without the YAML parser the server uses. */
    private fun expectedFrontMatter(name: String, description: String): JsonObject {
        val version = Regex("""(?m)^  version: "([0-9.]+)"\r?$""").find(skillsDir.resolve("$name/SKILL.md").readText())!!.groupValues[1]
        return JsonObject(
            mapOf(
                "name" to JsonPrimitive(name),
                "description" to JsonPrimitive(description),
                "license" to JsonPrimitive("Apache-2.0"),
                "metadata" to JsonObject(
                    mapOf("author" to JsonPrimitive("https://github.com/rnett/gradle-mcp"), "version" to JsonPrimitive(version))
                ),
            )
        )
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    @Test
    fun `front matter keeps each value's YAML type`() {
        val frontMatter = skillFrontMatter("---\nquoted: \"1.0\"\nnumber: 1\nflag: true\nlist: [a, \"2\"]\nnested:\n  url: https://example.com/a\n  version: \"1.5.0\"\n---\n\nbody: no\n")

        assertEquals(
            Json.parseToJsonElement(
                """{"quoted": "1.0", "number": 1, "flag": true, "list": ["a", "2"], "nested": {"url": "https://example.com/a", "version": "1.5.0"}}"""
            ),
            frontMatter
        )
    }
}
