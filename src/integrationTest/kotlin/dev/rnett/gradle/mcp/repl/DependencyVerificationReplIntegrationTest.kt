package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.TestFixturesBuildConfig
import dev.rnett.gradle.mcp.fixtures.gradle.testKotlinProject
import dev.rnett.gradle.mcp.gradle.GradleInvocationArguments
import dev.rnett.gradle.mcp.gradle.GradleProjectRoot
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import dev.rnett.gradle.mcp.tools.toOutputString
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * A project that verifies its dependencies, whose verification metadata lists only what its own build resolves, not the
 * REPL's compiler.
 */
class DependencyVerificationReplIntegrationTest : BaseReplIntegrationTest() {

    @BeforeAll
    fun setupProject() = runBlocking {
        initProject(testKotlinProject(hasTests = false) {
            buildScript(
                """
                plugins {
                    kotlin("jvm") version "${TestFixturesBuildConfig.KOTLIN_VERSION}"
                }

                repositories {
                    mavenCentral()
                }

                tasks.register("resolveRuntimeClasspath") {
                    val runtimeClasspath = configurations.runtimeClasspath
                    inputs.files(runtimeClasspath)
                    doLast { runtimeClasspath.get().files }
                }
                """.trimIndent()
            )
        })
        val written = provider.runBuild(
            GradleProjectRoot(project.pathString()),
            GradleInvocationArguments(additionalArguments = listOf("--write-verification-metadata", "sha256", "classes", "resolveRuntimeClasspath"))
        ).awaitFinished()
        check(written.outcome is BuildOutcome.Success) { "Writing the verification metadata failed:\n${written.toOutputString()}" }
        assertTrue(project.path().resolve("gradle/verification-metadata.xml").toFile().exists())
    }

    @Test
    fun `a session starts and runs a snippet`() = runTest(timeout = 10.minutes) {
        startRepl()
        assertTrue(runSnippet("com.example.greet(\"verified\")").contains("Hello, verified!"))
    }
}
