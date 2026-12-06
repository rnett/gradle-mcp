package dev.rnett.gradle.mcp.repl

import kotlin.test.Test
import kotlin.test.assertEquals

class ReplEnvironmentOutputTest {

    private fun config(vararg lines: String) = ReplEnvironmentOutput(lines.joinToString("\n") { "[gradle-mcp] [repl-env] $it" }).toConfig()

    @Test
    fun `a plugin option value containing a semicolon arrives whole`() {
        val config = config("compilerPluginOption=androidx.compose.compiler.plugins.kotlin:featureFlag=StrongSkipping;OptimizeNonSkippingGroups")
        assertEquals(
            listOf(KotlinCompilerPluginOption("androidx.compose.compiler.plugins.kotlin", "featureFlag", "StrongSkipping;OptimizeNonSkippingGroups")),
            config.compilerPluginOptions
        )
    }

    @Test
    fun `a plugin option an older KGP gives with the plugin prefix loses it`() {
        val config = config(
            "compilerPluginOption=plugin:org.jetbrains.kotlin.samWithReceiver:annotation=org.gradle.api.HasImplicitReceiver",
            "compilerPluginOption=org.jetbrains.kotlin.assignment:annotation=org.gradle.api.SupportsKotlinAssignmentOverloading"
        )
        assertEquals(
            listOf(
                KotlinCompilerPluginOption("org.jetbrains.kotlin.samWithReceiver", "annotation", "org.gradle.api.HasImplicitReceiver"),
                KotlinCompilerPluginOption("org.jetbrains.kotlin.assignment", "annotation", "org.gradle.api.SupportsKotlinAssignmentOverloading")
            ),
            config.compilerPluginOptions
        )
    }

    @Test
    fun `the project's language settings join its compiler arguments`() {
        val config = config(
            "compilerArgs=-jvm-target;17",
            "languageVersion=2.1",
            "apiVersion=2.0",
            "optIn=kotlin.RequiresOptIn;kotlinx.coroutines.ExperimentalCoroutinesApi",
            "progressiveMode=true"
        )
        assertEquals(
            listOf(
                "-jvm-target", "17",
                "-language-version", "2.1",
                "-api-version", "2.0",
                "-opt-in=kotlin.RequiresOptIn", "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
                "-progressive"
            ),
            config.compilerArgs
        )
    }

    @Test
    fun `a language version below 2 is raised to 2_0, and its API version kept`() {
        val config = config("languageVersion=1.9", "apiVersion=1.8")
        assertEquals(listOf("-language-version", "2.0", "-api-version", "1.8"), config.compilerArgs)
    }

    @Test
    fun `the session's Kotlin and the worker's classpath are read`() {
        val output = ReplEnvironmentOutput(
            listOf("kotlinVersion=2.2.21", "workerClasspath=a.jar;b.jar").joinToString("\n") { "[gradle-mcp] [repl-env] $it" }
        )
        assertEquals("2.2.21", output.toConfig().kotlinVersion)
        assertEquals(listOf("a.jar", "b.jar"), output.workerClasspath)
    }

    @Test
    fun `unset language settings add no arguments`() {
        val config = config("compilerArgs=", "progressiveMode=false")
        assertEquals(emptyList(), config.compilerArgs)
    }
}
