package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.TestFixturesBuildConfig
import dev.rnett.gradle.mcp.fixtures.gradle.testGradleProject
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestMethodOrder
import kotlin.test.assertTrue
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
    fun `the project's composable renders`() = runTest(timeout = 10.minutes) {
        runSnippetAndAssertImage(
            """
            import androidx.compose.ui.test.*
            import com.example.App

            runComposeUiTest {
                setContent { App() }
                responder.render(onRoot().captureToImage())
            }
            """.trimIndent(),
            "compose-blue-square.png"
        )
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
