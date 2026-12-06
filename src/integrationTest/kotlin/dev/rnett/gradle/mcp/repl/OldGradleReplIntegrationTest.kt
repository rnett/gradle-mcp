package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.fixtures.gradle.testJavaProject
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * The REPL on Gradle before 8.8, which lacks `gradle.lifecycle`.
 */
class OldGradleReplIntegrationTest : BaseReplIntegrationTest() {

    @Test
    fun `a session starts on Gradle 8_7 and runs a snippet calling a project class`() = runTest(timeout = 10.minutes) {
        initProject(testJavaProject(hasTests = false) {
            gradleVersion("8.7")
        })
        startRepl()

        val result = runSnippet("com.example.Hello.greet(\"Gradle 8.7\")")
        assertTrue(result.contains("Hello, Gradle 8.7!"), "Expected the project's greeting, but got: $result")
    }
}
