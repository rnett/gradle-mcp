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
 * A project on the 2.1 line, the newest below the floor, compiles with the floor's Kotlin: Kotlin's own K2 REPL exists on
 * 2.1, but its bugs keep it out, so the floor's cut-off has to fall between 2.1 and 2.2.
 */
class PreFloorLineReplIntegrationTest : BaseReplIntegrationTest() {

    @BeforeAll
    fun setupProject() = runBlocking {
        initProject(testGradleProject {
            // KGP 2.1 supports Gradle up to 8.12.
            gradleVersion("8.10")
            buildScript(
                """
                plugins {
                    kotlin("jvm") version "2.1.21"
                }

                repositories {
                    mavenCentral()
                }
                """.trimIndent()
            )
            file(
                "src/main/kotlin/com/example/Hello.kt", """
                package com.example
                fun greet(name: String) = "Hello, ${'$'}name!"
                """.trimIndent()
            )
        })
    }

    @Test
    fun `the session compiles with the floor's Kotlin`() = runTest(timeout = 10.minutes) {
        assertEquals(TestFixturesBuildConfig.KOTLIN_2_2_20_VERSION, resolveEnvironment().config.kotlinVersion)
    }
}
