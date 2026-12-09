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
import kotlin.time.Duration.Companion.minutes


@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class ComposeReplIntegrationTest : BaseReplIntegrationTest() {

    @BeforeAll
    fun setupComposeProject() = runBlocking {
        initProject(testGradleProject {
            buildScript(
                """
            plugins {
                kotlin("jvm") version "${TestFixturesBuildConfig.KOTLIN_VERSION}"
                id("org.jetbrains.compose") version "${TestFixturesBuildConfig.COMPOSE_VERSION}"
                id("org.jetbrains.kotlin.plugin.compose") version "${TestFixturesBuildConfig.KOTLIN_VERSION}"
            }
            
            repositories {
                mavenCentral()
                google()
                maven("https://maven.pkg.jetbrains.space/public/p/compose/dev")
            }
            
            dependencies {
                implementation(compose.desktop.currentOs)
                @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
                implementation(compose.desktop.uiTestJUnit4)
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
    }

    private val renderApp = """
        import androidx.compose.ui.test.*
        import androidx.compose.ui.graphics.*
        import androidx.compose.ui.Modifier
        import com.example.App
        import dev.rnett.gradle.mcp.repl.api.Responder
        
        @OptIn(ExperimentalTestApi::class)
        runComposeUiTest {
            setContent {
                App()
            }
            val node = onRoot()
            node.assertExists()
            
            val bitmap = node.captureToImage()
            responder.render(bitmap) // Should be rendered as image/png
        }
    """.trimIndent()

    @Test
    @Order(1)
    fun `Compose UI test works in REPL`() = runTest(timeout = 10.minutes) {
        startRepl()
        // Test Compose rendering via UI test
        runSnippetAndAssertImage(renderApp, "compose-blue-square.png")
    }

    @Test
    @Order(2)
    fun `a snippet blocked inside a Compose UI test is cancelled and the next one renders`() = runTest(timeout = 10.minutes) {
        val marker = startMarker()
        runAndCancel(
            """
            import androidx.compose.ui.test.*
            import com.example.App

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent { App() }
                ${signalStarted(marker)}
                Thread.sleep(Long.MAX_VALUE)
            }
            """.trimIndent(),
            marker
        )

        runSnippetAndAssertImage(renderApp, "compose-blue-square.png")
    }
}
