package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.TestFixturesBuildConfig
import dev.rnett.gradle.mcp.fixtures.gradle.testGradleProject
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

/**
 * A `kotlin-dsl` project on Gradle 8.10, whose Kotlin is Gradle's embedded 1.9.24: the session compiles with the floor's
 * Kotlin, with `kotlin-dsl`'s sam-with-receiver plugin resolved again at that version.
 */
class KotlinDslReplIntegrationTest : BaseReplIntegrationTest() {

    @BeforeAll
    fun setupProject() = runBlocking {
        initProject(testGradleProject {
            gradleVersion("8.10")
            buildScript(
                """
                plugins {
                    `kotlin-dsl`
                }

                repositories {
                    mavenCentral()
                    gradlePluginPortal()
                }
                """.trimIndent()
            )
            file(
                "src/main/kotlin/com/example/Conventions.kt", """
                package com.example
                fun conventionGroup() = "conventions"
                """.trimIndent()
            )
        })
        startRepl()
    }

    @Test
    fun `a snippet using a Gradle Action with a receiver compiles`() = runTest(timeout = 10.minutes) {
        assertEquals(TestFixturesBuildConfig.KOTLIN_2_2_20_VERSION, resolveEnvironment().config.kotlinVersion)

        // `this` is the task only with sam-with-receiver; without it, the lambda has no receiver and this doesn't compile.
        runSnippet(
            """
            fun registerTask(project: org.gradle.api.Project) {
                project.tasks.register("hello") { this.group = com.example.conventionGroup() }
            }
            """.trimIndent()
        )
    }
}
