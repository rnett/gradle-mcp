package dev.rnett.gradle.mcp.dependencies.search

import dev.rnett.gradle.mcp.PRINTLN
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.dependencies.DefaultGradleDependencyService
import dev.rnett.gradle.mcp.dependencies.DependencyRequestOptions
import dev.rnett.gradle.mcp.dependencies.GradleDependencyService
import dev.rnett.gradle.mcp.dependencies.model.GradleDependency
import dev.rnett.gradle.mcp.fixtures.gradle.GradleProjectFixture
import dev.rnett.gradle.mcp.fixtures.gradle.testGradleProject
import dev.rnett.gradle.mcp.fixtures.gradle.withTestGradleDefaults
import dev.rnett.gradle.mcp.gradle.BuildManager
import dev.rnett.gradle.mcp.gradle.DefaultGradleProvider
import dev.rnett.gradle.mcp.gradle.GradleProjectRoot
import dev.rnett.gradle.mcp.gradle.GradleProvider
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * Update checks and source downloads look up a build-classpath dependency in the build script's repositories
 * and a project dependency in the project's, never the other way round.
 * Each module is also published, at a different version, to the repository it must not be looked up in.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BuildscriptRepositoriesIntegrationTest {

    private lateinit var provider: GradleProvider
    private lateinit var service: GradleDependencyService
    private lateinit var project: GradleProjectFixture

    @BeforeAll
    fun setupAll() {
        provider = DefaultGradleProvider(buildManager = BuildManager()).withTestGradleDefaults()
        service = DefaultGradleDependencyService(provider)

        project = testGradleProject {
            useKotlinDsl(true)
            mavenModule("buildscript-repo", GROUP, "plugin-lib", listOf("1.0.0", "2.0.0"))
            mavenModule("project-repo", GROUP, "plugin-lib", listOf("1.0.0", "9.0.0"))
            mavenModule("project-repo", GROUP, "project-lib", listOf("1.0.0", "1.5.0"))
            mavenModule("buildscript-repo", GROUP, "project-lib", listOf("1.0.0", "9.0.0"))
            file("buildscript-repo/${GROUP.replace('.', '/')}/plugin-lib/1.0.0/plugin-lib-1.0.0-sources.jar", "sources")
            buildScript(
                """
                buildscript {
                    repositories { maven { url = uri("buildscript-repo") } }
                    dependencies { classpath("$GROUP:plugin-lib:1.0.0") }
                }
                plugins { id("java") }
                repositories { maven { url = uri("project-repo") } }
                dependencies { implementation("$GROUP:project-lib:1.0.0") }
                """.trimIndent()
            )
        }
    }

    @AfterAll
    fun cleanupAll() {
        provider.close()
        project.close()
    }

    @Test
    fun `update checks look up each dependency in the repositories that resolved it`() = runTest(timeout = 180.seconds) {
        val deps = report(DependencyRequestOptions(checkUpdates = true, excludeBuildscript = false))

        val pluginLib = deps.getValue("buildscript:classpath").getValue("plugin-lib")
        assertTrue(pluginLib.updatesChecked, "The build-classpath dependency should have been checked")
        assertEquals("2.0.0", pluginLib.latestVersion, "The build-classpath dependency should be checked against the build script's repositories")

        val projectLib = deps.getValue("compileClasspath").getValue("project-lib")
        assertEquals("1.5.0", projectLib.latestVersion, "The project dependency should be checked against the project's repositories")
    }

    @Test
    fun `sources of a build-classpath dependency are downloaded from the build script's repositories`() = runTest(timeout = 180.seconds) {
        val deps = report(DependencyRequestOptions(configuration = "buildscript:classpath", downloadSources = true, excludeBuildscript = false))

        val pluginLib = deps.getValue("buildscript:classpath").getValue("plugin-lib")
        assertNotNull(pluginLib.sourcesFile, "Sources published only to the build script's repository should be found")
    }

    private suspend fun report(options: DependencyRequestOptions): Map<String, Map<String, GradleDependency>> {
        val report = with(ProgressReporter.PRINTLN) {
            service.getDependencies(GradleProjectRoot(project.pathString()), options = options)
        }
        return report.projects.flatMap { it.configurations }.associate { config ->
            config.name to config.dependencies.filter { it.group == GROUP }.associateBy { it.name }
        }
    }

    private companion object {
        const val GROUP = "com.example.buildscriptrepos"
    }
}
