package dev.rnett.gradle.mcp.dependencies

import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DependencyReportNarrowingTest {

    // A Kotlin/JVM project prints a Java and a Kotlin `main` source set; the init script takes the Java one for `main`.
    private val printed = DefaultGradleDependencyService(mockk(relaxed = true)).parsePrintedReport(
        """
        [gradle-mcp] [DEPENDENCIES] PROJECT | :app | project ':app'
        [gradle-mcp] [DEPENDENCIES] SOURCESET | :app | main | compileClasspath | true
        [gradle-mcp] [DEPENDENCIES] SOURCESET | :app | __mcp_buildscript__ | buildscript:classpath | true
        [gradle-mcp] [DEPENDENCIES] SOURCESET | :app | kotlin:main | compileClasspath,kotlinExtra | true
        [gradle-mcp] [DEPENDENCIES] CONFIGURATION | :app | compileClasspath | true | | | false |
        [gradle-mcp] [DEPENDENCIES] DEP | :app | * | g:a:1 | g | a | 1 | | | true
        [gradle-mcp] [DEPENDENCIES] DEP | :app | ** | g:b:1 | g | b | 1 | | | false
        [gradle-mcp] [DEPENDENCIES] CONFIGURATION | :app | kotlinExtra | true | | | false |
        [gradle-mcp] [DEPENDENCIES] DEP | :app | * | g:k:1 | g | k | 1 | | | true
        [gradle-mcp] [DEPENDENCIES] CONFIGURATION | :app | buildscript:classpath | true | | | false |
        [gradle-mcp] [DEPENDENCIES] DEP | :app | * | g:p:1 | g | p | 1 | | | true
        """.trimIndent()
    )

    private val everything = DependencyRequestOptions(excludeBuildscript = false)

    private fun configurationsFor(projectPath: String?, options: DependencyRequestOptions, printedFor: DependencyRequestOptions = everything) =
        printed.narrowedTo(null, printedFor, projectPath, options)?.projects?.single()?.configurations?.map { it.name }

    @Test
    fun `a source set's name takes the Java source set before the Kotlin one`() {
        assertEquals(listOf("compileClasspath"), configurationsFor(":app", DependencyRequestOptions(sourceSet = "main")))
        assertEquals(listOf("compileClasspath", "kotlinExtra"), configurationsFor(":app", DependencyRequestOptions(sourceSet = "kotlin:main")))
        assertEquals(listOf("buildscript:classpath"), configurationsFor(":app", DependencyRequestOptions(sourceSet = "buildscript")))
    }

    @Test
    fun `the plugins are left out as the init script leaves them out`() {
        assertEquals(listOf("compileClasspath", "kotlinExtra"), configurationsFor(null, DependencyRequestOptions(excludeBuildscript = true)))
        assertEquals(listOf("buildscript:classpath"), configurationsFor(null, DependencyRequestOptions(excludeBuildscript = true, configuration = "buildscript:classpath")))
    }

    @Test
    fun `a direct-only question cuts the tree before the dependency filter`() {
        val direct = printed.narrowedTo(null, everything, ":app", DependencyRequestOptions(onlyDirect = true, dependency = "g:a:.*"))
        assertEquals(emptyList(), direct?.projects?.single()?.configurations?.single { it.name == "compileClasspath" }?.dependencies?.single()?.children)
        // `b` is only transitive, so a direct-only filter for it matches nothing, a message only Gradle gives.
        assertNull(printed.narrowedTo(null, everything, ":app", DependencyRequestOptions(onlyDirect = true, dependency = "g:b:.*")))
    }

    @Test
    fun `a configuration or project the report can't vouch for is left to Gradle`() {
        // Missing from a report that printed every configuration: the init script fails the run for one project.
        assertNull(configurationsFor(":app", DependencyRequestOptions(configuration = "missing")))
        // A report printed for one source set can't say whether another configuration exists.
        assertNull(configurationsFor(null, DependencyRequestOptions(sourceSet = "main", configuration = "missing"), printedFor = DependencyRequestOptions(sourceSet = "main")))
        assertNull(configurationsFor(":other", DependencyRequestOptions()))
    }
}
