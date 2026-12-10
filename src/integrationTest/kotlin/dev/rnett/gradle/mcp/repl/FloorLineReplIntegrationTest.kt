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
 * A project on the floor's release line at an older patch than the floor release keeps its own compiler: the floor is a
 * release line, not a version.
 */
class FloorLineReplIntegrationTest : BaseReplIntegrationTest() {

    private val firstFloorRelease = TestFixturesBuildConfig.KOTLIN_2_2_20_VERSION.substringBeforeLast('.') + ".0"

    @BeforeAll
    fun setupProject() = runBlocking {
        initProject(testGradleProject {
            buildScript(
                """
                plugins {
                    kotlin("jvm") version "$firstFloorRelease"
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
    fun `the session compiles with the project's own Kotlin`() = runTest(timeout = 10.minutes) {
        assertEquals(firstFloorRelease, resolveEnvironment().config.kotlinVersion)
    }
}
