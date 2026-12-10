package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.TestFixturesBuildConfig
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class Kotlin23ReplIntegrationTest : KotlinLineReplIntegrationTest(TestFixturesBuildConfig.KOTLIN_2_3_20_VERSION, composeVersion = "1.10.3", serializationVersion = "1.10.0") {

    @Test
    @Order(10)
    fun `the session compiles with the project's Kotlin and its plugins as its build uses them`() = runTest(timeout = 10.minutes) {
        val environment = resolveEnvironment()
        assertEquals(kotlinVersion, environment.config.kotlinVersion)

        val workerJars = environment.workerClasspath.map { File(it).name }
        assertTrue("kotlin-compiler-embeddable-$kotlinVersion.jar" in workerJars, "Worker classpath: $workerJars")

        val pluginJars = environment.config.pluginsClasspath.map { File(it).name }
        for (plugin in listOf("kotlin-serialization-compiler-plugin-embeddable", "kotlin-compose-compiler-plugin-embeddable")) {
            assertTrue("$plugin-$kotlinVersion.jar" in pluginJars, "Plugin classpath: $pluginJars")
        }
    }
}
