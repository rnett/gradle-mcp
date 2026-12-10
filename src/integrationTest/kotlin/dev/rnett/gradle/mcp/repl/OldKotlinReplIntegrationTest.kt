package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.TestFixturesBuildConfig
import dev.rnett.gradle.mcp.fixtures.gradle.testGradleProject
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestMethodOrder
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * A project below the REPL's floor, on Kotlin 2.0.21 and Gradle 8.7, without coroutines or kotlin-reflect: snippets compile
 * with the floor's Kotlin against the project's own stdlib.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class OldKotlinReplIntegrationTest : BaseReplIntegrationTest() {

    @BeforeAll
    fun setupProject() = runBlocking {
        initProject(testGradleProject {
            gradleVersion("8.7")
            buildScript(
                """
                plugins {
                    kotlin("jvm") version "2.0.21"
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
        startRepl()
    }

    private suspend fun assertCompileError(code: String, expected: String) {
        val result = callRun(code)
        val text = result.content.filterIsInstance<TextContent>().joinToString("\n") { it.text!! }
        assertTrue(result.isError == true && "Compilation Error" in text && expected in text, "Expected a compile error naming `$expected` for `$code`, but got: $text")
    }

    @Test
    @Order(1)
    fun `the session compiles with the floor's Kotlin`() = runTest(timeout = 10.minutes) {
        assertEquals(TestFixturesBuildConfig.KOTLIN_2_2_20_VERSION, resolveEnvironment().config.kotlinVersion)
    }

    @Test
    @Order(2)
    fun `a snippet calling a project class runs`() = runTest(timeout = 10.minutes) {
        val result = runSnippet("com.example.greet(\"Kotlin 2.0\")")
        assertTrue(result.contains("Hello, Kotlin 2.0!"), "Expected the project's greeting, but got: $result")
    }

    @Test
    @Order(3)
    fun `a snippet calling a stdlib function newer than the project's fails to compile`() = runTest(timeout = 10.minutes) {
        // kotlin.time.Clock came in Kotlin 2.1.20, after the project's stdlib.
        assertCompileError("kotlin.time.Clock.System.now()", "Clock")
    }

    @Test
    @Order(4)
    fun `a snippet using a language feature newer than the project's language version fails to compile`() = runTest(timeout = 10.minutes) {
        // Guard conditions in `when` are stable from Kotlin 2.2, the session's compiler, but the project's language version is 2.0.
        assertCompileError(
            """
            val x: Any = 1
            when (x) {
                is Int if x > 0 -> "positive"
                else -> "other"
            }
            """.trimIndent(),
            "language version"
        )
    }

    @Test
    @Order(5)
    fun `snippets see neither coroutines nor kotlin-reflect, which only the worker has`() = runTest(timeout = 10.minutes) {
        assertCompileError("kotlinx.coroutines.Dispatchers.Default", "kotlinx")
        assertCompileError("kotlin.reflect.full.IllegalCallableAccessException::class", "full")
        assertTrue(runSnippet("1 + 1").contains("2"))
    }
}
