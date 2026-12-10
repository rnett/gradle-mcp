package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.TestFixturesBuildConfig
import dev.rnett.gradle.mcp.fixtures.gradle.testGradleProject
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestMethodOrder
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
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
 * The REPL on a project at the newest bug-fix release of one Kotlin feature release it supports, with Compose and
 * kotlinx-serialization at versions built for it. Each supported feature release has a subclass (design/invariants.md,
 * "Project runtime"), which `KotlinLinesCatalogTest` finds by its `TestFixturesBuildConfig` field.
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

    @Test
    @Order(6)
    fun `a later snippet uses what an earlier one declared with Compose's value classes`() = runTest(timeout = 10.minutes) {
        // Value classes in an earlier snippet's signatures broke later snippets from Kotlin 2.3.20 until the worker's value-class fix.
        runSnippet(
            """
            import androidx.compose.foundation.background
            import androidx.compose.foundation.layout.Box
            import androidx.compose.foundation.layout.size
            import androidx.compose.runtime.Composable
            import androidx.compose.runtime.mutableStateOf
            import androidx.compose.ui.Modifier
            import androidx.compose.ui.graphics.Color
            import androidx.compose.ui.graphics.toArgb
            import androidx.compose.ui.unit.Dp

            fun argbOf(color: Color): Int = color.toArgb()
            val heldColor = Color.Red
            val switched = mutableStateOf(false)

            @Composable
            fun Tile(color: Color, size: Dp) {
                Box(Modifier.size(size).background(if (switched.value) heldColor else color))
            }
            """.trimIndent()
        )
        val response = callRun(
            """
            import androidx.compose.ui.test.*
            import androidx.compose.ui.unit.dp

            runComposeUiTest {
                setContent { Tile(Color.Blue, 100.dp) }
                responder.render(onRoot().captureToImage())
                runOnIdle { switched.value = true }
                responder.render(onRoot().captureToImage())
            }
            argbOf(heldColor) == Color.Red.toArgb()
            """.trimIndent()
        )
        assertTrue(response.isError != true, "Snippet failed: ${response.text}")
        assertTrue(response.text.trim().endsWith("true"), "Expected the helper's result, but got: ${response.text}")
        val corners = response.content.filterIsInstance<ImageContent>().map { png ->
            ImageIO.read(ByteArrayInputStream(Base64.getDecoder().decode(png.data))).getRGB(10, 10)
        }
        assertEquals(listOf(Color.BLUE.rgb, Color.RED.rgb), corners, "Expected the tile blue, then red once the state changed")
    }

    @Test
    @Order(7)
    fun `a snippet declares with library value classes everywhere a signature can hold one`() = runTest(timeout = 10.minutes) {
        // Each declaration is used by one of the value-class cases below. Before Kotlin 2.3.20 they show the fix changes nothing.
        runSnippet(
            """
            import androidx.compose.ui.graphics.Color
            import androidx.compose.ui.unit.Dp
            import androidx.compose.ui.unit.dp
            import kotlin.time.Duration
            import kotlin.time.Duration.Companion.seconds

            fun widthOf(size: Dp): Float = size.value
            fun Dp.doubledValue(): Float = (this * 2).value
            fun makeU(v: Int): UInt = v.toUInt()
            fun withDefault(d: Duration = 7.seconds) = d.inWholeSeconds
            val heldDp = 5.dp
            class Panel(val width: Dp) {
                fun widen(by: Dp) = (width + by).value
            }
            data class Swatch(val color: Color)
            fun panelOf(width: Dp) = Panel(width)
            fun swatchOf(color: Color) = Swatch(color)
            interface Measurer {
                fun measure(d: Duration): Long
            }
            fun useMeasurer(m: Measurer) = m.measure(3.seconds)
            fun parsed(s: String): Result<Int> = s.toIntOrNull()?.let { Result.success(it) } ?: Result.failure(NumberFormatException(s))
            """.trimIndent()
        )
        // On its own, since without the fix these two clash in the snippet that declares them.
        runSnippet(
            """
            fun over(u: UInt) = "uint"
            fun over(i: Int) = "int"
            """.trimIndent()
        )
    }

    /**
     * [onKotlin22]: the snippet to run before Kotlin 2.3.0 instead, building the class an earlier snippet declared through that
     * snippet's factory, since Kotlin 2.2's Compose compiler crashes on the constructor call (design/known-issues.md).
     */
    class ValueClassCase(val name: String, val snippet: String, val expected: String, val onKotlin22: String? = null) {
        override fun toString() = name
    }

    fun valueClassCases() = listOf(
        ValueClassCase("a parameter", "import androidx.compose.ui.unit.dp\nwidthOf(4.dp)", "4.0"),
        ValueClassCase("an extension receiver", "import androidx.compose.ui.unit.dp\n3.dp.doubledValue()", "6.0"),
        ValueClassCase("a return type", "makeU(9).toString()", "9"),
        ValueClassCase("a default argument", "withDefault()", "7"),
        ValueClassCase("a top-level val", "heldDp.value", "5.0"),
        ValueClassCase(
            "a snippet class's method",
            "import androidx.compose.ui.unit.dp\nPanel(3.dp).widen(1.dp)",
            "4.0",
            onKotlin22 = "import androidx.compose.ui.unit.dp\npanelOf(3.dp).widen(1.dp)"
        ),
        ValueClassCase(
            "a snippet class's property",
            "import androidx.compose.ui.unit.dp\nPanel(3.dp).width.value",
            "3.0",
            onKotlin22 = "import androidx.compose.ui.unit.dp\npanelOf(3.dp).width.value"
        ),
        ValueClassCase(
            "a data class property, its copy and component1",
            "import androidx.compose.ui.graphics.Color\nSwatch(Color.Red).copy(color = Color.Blue).component1() == Color.Blue",
            "true",
            onKotlin22 = "import androidx.compose.ui.graphics.Color\nswatchOf(Color.Red).copy(color = Color.Blue).component1() == Color.Blue"
        ),
        ValueClassCase(
            "a snippet interface's method, implemented in a later snippet",
            "import kotlin.time.Duration\nuseMeasurer(object : Measurer { override fun measure(d: Duration) = d.inWholeSeconds * 10 })",
            "30"
        ),
        ValueClassCase("a function returning Result", "parsed(\"12\").getOrThrow()", "12"),
        ValueClassCase("overloads that differ only by UInt against Int", "over(1u) + over(1)", "uintint"),
    )

    @ParameterizedTest(name = "a later snippet uses {0} declared with a value class")
    @MethodSource("valueClassCases")
    @Order(8)
    fun `a later snippet uses what an earlier one declared with a library value class`(case: ValueClassCase) = runTest(timeout = 10.minutes) {
        val response = callRun(case.onKotlin22?.takeIf { isBefore(2, 3, 0) } ?: case.snippet)
        assertTrue(response.isError != true, "${case.name}: the snippet failed: ${response.text}")
        assertEquals(case.expected, response.text.trim(), case.name)
    }

    @Test
    @Order(9)
    fun `a later snippet calls a method of a value class an earlier snippet declared`() = runTest(timeout = 10.minutes) {
        assumeFalse(isBefore(2, 3, 20), "Kotlin $kotlinVersion rejects a value class declared in a snippet")

        runSnippet(
            """
            @JvmInline
            value class Meters(val value: Int) {
                fun doubled() = Meters(value * 2)
            }
            """.trimIndent()
        )
        val response = callRun("Meters(3).doubled().value")
        assertTrue(response.isError != true, "The snippet failed: ${response.text}")
        assertEquals("6", response.text.trim())
    }

    private fun isBefore(major: Int, minor: Int, patch: Int): Boolean {
        val line = kotlinVersion.split('.').map { it.toInt() }
        return compareValuesBy(line, listOf(major, minor, patch), { it[0] }, { it[1] }, { it[2] }) < 0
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

// Each language release (x.y.0) takes the Compose and serialization versions its tooling release (x.y.20) does.
class Kotlin220ReplIntegrationTest : KotlinLineReplIntegrationTest(TestFixturesBuildConfig.KOTLIN_2_2_0_VERSION, composeVersion = "1.9.3", serializationVersion = "1.9.0")

class Kotlin230ReplIntegrationTest : KotlinLineReplIntegrationTest(TestFixturesBuildConfig.KOTLIN_2_3_0_VERSION, composeVersion = "1.10.3", serializationVersion = "1.10.0")

class Kotlin240ReplIntegrationTest : KotlinLineReplIntegrationTest(TestFixturesBuildConfig.KOTLIN_2_4_0_VERSION, composeVersion = "1.11.1", serializationVersion = "1.11.0")

class Kotlin24ReplIntegrationTest : KotlinLineReplIntegrationTest(TestFixturesBuildConfig.KOTLIN_2_4_20_VERSION, composeVersion = "1.11.1", serializationVersion = "1.11.0")

class CatalogKotlinReplIntegrationTest : KotlinLineReplIntegrationTest(
    TestFixturesBuildConfig.KOTLIN_VERSION,
    composeVersion = TestFixturesBuildConfig.COMPOSE_VERSION,
    serializationVersion = TestFixturesBuildConfig.KOTLINX_SERIALIZATION_VERSION
)
