package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.TestFixturesBuildConfig
import dev.rnett.gradle.mcp.fixtures.gradle.testGradleProject
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestMethodOrder
import java.awt.Color
import java.io.ByteArrayInputStream
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.minutes

/**
 * The REPL on a project at the latest patch of one Kotlin line it supports, with Compose and kotlinx-serialization at
 * versions built for that line. Each supported line has a subclass (design/invariants.md, "Project runtime").
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
abstract class KotlinLineReplIntegrationTest(
    protected val kotlinVersion: String,
    private val composeVersion: String,
    private val serializationVersion: String
) : BaseReplIntegrationTest() {

    @BeforeAll
    fun setupProject() = runBlocking {
        initProject(testGradleProject {
            buildScript(
                """
                plugins {
                    kotlin("jvm") version "$kotlinVersion"
                    kotlin("plugin.serialization") version "$kotlinVersion"
                    kotlin("plugin.compose") version "$kotlinVersion"
                }

                repositories {
                    mavenCentral()
                    google()
                }

                dependencies {
                    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:$serializationVersion")
                    implementation("org.jetbrains.compose.desktop:desktop-jvm-${composeDesktopTarget()}:$composeVersion")
                    implementation("org.jetbrains.compose.ui:ui-test-junit4:$composeVersion")
                }
                """.trimIndent()
            )
            file(
                "src/main/kotlin/com/example/Util.kt", """
                package com.example
                object Util {
                    fun getMessage() = "Hello from Kotlin $kotlinVersion"
                }
                """.trimIndent()
            )
            file(
                "src/main/kotlin/com/example/App.kt", """
                package com.example
                import androidx.compose.foundation.background
                import androidx.compose.foundation.layout.Box
                import androidx.compose.foundation.layout.size
                import androidx.compose.runtime.Composable
                import androidx.compose.ui.Modifier
                import androidx.compose.ui.graphics.Color
                import androidx.compose.ui.unit.dp

                @Composable
                fun App() {
                    Box(Modifier.size(100.dp).background(Color.Blue))
                }
                """.trimIndent()
            )
        })
        // Opted in here rather than with `@OptIn` on the snippet's call, which Kotlin 2.2's REPL compiler crashes on.
        startRepl(optIn = listOf("androidx.compose.ui.test.ExperimentalTestApi"))
    }

    @Test
    @Order(1)
    fun `a snippet calling the project runs`() = runTest(timeout = 10.minutes) {
        assertTrue(runSnippet("1 + 1").contains("2"))
        val result = runSnippet("com.example.Util.getMessage()")
        assertTrue(result.contains("Hello from Kotlin $kotlinVersion"), "Expected the project's message, but got: $result")
    }

    @Test
    @Order(2)
    fun `a Serializable class declared in a snippet encodes`() = runTest(timeout = 10.minutes) {
        val result = runSnippet(
            """
            import kotlinx.serialization.*
            import kotlinx.serialization.json.*

            @Serializable
            data class TestData(val name: String, val value: Int)

            Json.encodeToString(TestData("test", 123))
            """.trimIndent()
        )
        assertTrue(result.contains("""{"name":"test","value":123}"""), "Expected JSON, but got: $result")
    }

    @Test
    @Order(3)
    fun `the project's composable renders at the skill's size and density`() = runTest(timeout = 10.minutes) {
        // The call and import as the verifying-compose-ui skill gives them for this line's Compose version.
        val entryPoint = if (composeVersion.split('.').let { (major, minor) -> major.toInt() > 1 || minor.toInt() >= 11 }) {
            "androidx.compose.ui.test.v2.runSkikoComposeUiTest"
        } else {
            "androidx.compose.ui.test.runSkikoComposeUiTest"
        }
        val response = callRun(
            """
            import androidx.compose.ui.geometry.Size
            import androidx.compose.ui.test.*
            import androidx.compose.ui.unit.Density
            import $entryPoint
            import com.example.App

            val d = 2f
            runSkikoComposeUiTest(size = Size(150 * d, 120 * d), density = Density(d)) {
                setContent { App() }
                responder.render(captureToImage())
            }
            """.trimIndent()
        )
        assertTrue(response.isError != true, "Snippet failed: ${response.text}")
        val png = response.content.filterIsInstance<ImageContent>().singleOrNull() ?: fail("Expected one image, but got: ${response.content}")
        val image = ImageIO.read(ByteArrayInputStream(Base64.getDecoder().decode(png.data)))

        assertEquals(300 to 240, image.width to image.height, "Expected the 150×120 dp scene at density 2 in pixels")
        // App's 100 dp square spans 200 px at density 2.
        assertEquals(Color.BLUE.rgb, image.getRGB(190, 190), "Expected the square at (190, 190)")
        assertNotEquals(Color.BLUE.rgb, image.getRGB(210, 10), "Expected no square at (210, 10)")
    }

    @Test
    @Order(4)
    fun `a composable declared in a snippet renders`() = runTest(timeout = 10.minutes) {
        runSnippetAndAssertImage(
            """
            import androidx.compose.foundation.background
            import androidx.compose.foundation.layout.Box
            import androidx.compose.foundation.layout.size
            import androidx.compose.runtime.Composable
            import androidx.compose.ui.Modifier
            import androidx.compose.ui.graphics.Color
            import androidx.compose.ui.test.*
            import androidx.compose.ui.unit.dp

            @Composable
            fun Square() {
                Box(Modifier.size(100.dp).background(Color.Blue))
            }

            runComposeUiTest {
                setContent { Square() }
                responder.render(onRoot().captureToImage())
            }
            """.trimIndent(),
            "compose-blue-square.png"
        )
    }

    @Test
    @Order(5)
    fun `a cancelled snippet stops and the session keeps its state`() = runTest(timeout = 10.minutes) {
        runSnippet("val a = 1")
        val marker = startMarker()
        runAndCancel("val b = 2; ${signalStarted(marker)}; Thread.sleep(Long.MAX_VALUE)", marker)

        val a = runSnippet("a")
        assertTrue(a.trim() == "1", "Expected the session's earlier value, but got: $a")
        val b = callRun("b")
        assertTrue(b.isError == true && "Unresolved reference" in b.text, "Expected the cancelled snippet's declaration to be gone, but got: ${b.text}")
    }

    private fun composeDesktopTarget(): String {
        val os = System.getProperty("os.name").lowercase().let {
            when {
                "win" in it -> "windows"
                "mac" in it -> "macos"
                else -> "linux"
            }
        }
        val arch = if (System.getProperty("os.arch") in setOf("aarch64", "arm64")) "arm64" else "x64"
        return "$os-$arch"
    }
}

class Kotlin24ReplIntegrationTest : KotlinLineReplIntegrationTest(TestFixturesBuildConfig.KOTLIN_2_4_VERSION, composeVersion = "1.11.1", serializationVersion = "1.11.0")

class CatalogKotlinReplIntegrationTest : KotlinLineReplIntegrationTest(
    TestFixturesBuildConfig.KOTLIN_VERSION,
    composeVersion = TestFixturesBuildConfig.COMPOSE_VERSION,
    serializationVersion = TestFixturesBuildConfig.KOTLINX_SERIALIZATION_VERSION
)
