package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.TestFixturesBuildConfig
import dev.rnett.gradle.mcp.fixtures.gradle.testGradleProject
import dev.rnett.gradle.mcp.tools.ToolNames
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * A project whose `compilerVersion` names a Kotlin newer than the catalog's keeps it: the session tries that compiler rather
 * than capping it at the newest this gradle-mcp was built with. 2.99.0 will never exist, so resolving the REPL's own Kotlin
 * artifacts at it fails. The project has no sources, so its own compile never resolves its compiler first.
 */
class NewerKotlinReplIntegrationTest : BaseReplIntegrationTest() {

    private val newerKotlin = "2.99.0"

    @BeforeAll
    fun setupProject() = runBlocking {
        initProject(testGradleProject {
            buildScript(
                """
                import org.jetbrains.kotlin.buildtools.api.ExperimentalBuildToolsApi
                import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi

                plugins {
                    kotlin("jvm") version "${TestFixturesBuildConfig.KOTLIN_VERSION}"
                }

                repositories {
                    mavenCentral()
                }

                kotlin {
                    @OptIn(ExperimentalBuildToolsApi::class, ExperimentalKotlinGradlePluginApi::class)
                    compilerVersion.set("$newerKotlin")
                }

                // The project's own compile, which the configuration cache resolves while storing the task graph, keeps
                // the catalog's Kotlin, so the only Kotlin resolved at $newerKotlin is the REPL's.
                configurations.named("kotlinBuildToolsApiClasspath") {
                    resolutionStrategy.eachDependency {
                        if (requested.version == "$newerKotlin") useVersion("${TestFixturesBuildConfig.KOTLIN_VERSION}")
                    }
                }
                """.trimIndent()
            )
        })
    }

    @Test
    fun `start resolves the REPL's Kotlin at the project's newer compiler version`() = runTest(timeout = 10.minutes) {
        val result = server.client.callTool(
            ToolNames.REPL, mapOf(
                "command" to "start",
                "projectRoot" to project.path().toString(),
                "projectPath" to ":",
                "sourceSet" to "main"
            )
        ) as CallToolResult
        val text = result.content.filterIsInstance<TextContent>().joinToString("\n") { it.text!! }

        val replArtifacts = listOf("kotlin-scripting-compiler-embeddable", "kotlin-scripting-jvm").map { "org.jetbrains.kotlin:$it:$newerKotlin" }
        assertTrue(result.isError == true && replArtifacts.any { it in text }, "Expected start to fail resolving one of $replArtifacts, but got: $text")
    }
}
