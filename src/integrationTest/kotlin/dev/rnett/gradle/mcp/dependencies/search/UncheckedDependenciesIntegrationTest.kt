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
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * Update checks on a project whose checks all succeed, with one dependency that doesn't resolve: entries the check never covered,
 * the unresolved dependency and the entries of a configuration that only declares dependencies, must not read as failed checks.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UncheckedDependenciesIntegrationTest {

    private lateinit var provider: GradleProvider
    private lateinit var service: GradleDependencyService
    private lateinit var project: GradleProjectFixture

    @BeforeAll
    fun setupAll() {
        provider = DefaultGradleProvider(buildManager = BuildManager()).withTestGradleDefaults()
        service = DefaultGradleDependencyService(provider)
        project = testGradleProject {
            useKotlinDsl(true)
            mavenModule("repo", GROUP, "present", listOf("1.0.0", "2.0.0"))
            buildScript(
                """
                plugins { id("java") }
                repositories { maven { url = uri("repo") } }
                dependencies {
                    implementation("$GROUP:present:1.0.0")
                    implementation("$GROUP:missing:1.0.0")
                }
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
    fun `entries the check never covered are not marked as failed checks`() = runTest(timeout = 180.seconds) {
        val configurations = report(configuration = null)

        val classpath = configurations.getValue("compileClasspath")
        assertEquals("2.0.0", classpath.getValue("present").latestVersion, "The resolved dependency's check should succeed")
        assertTrue(classpath.getValue("missing").updatesChecked, "A dependency that didn't resolve was never checked, so it must not be marked skipped")

        val declaring = configurations.getValue("implementation")
        declaring.values.forEach {
            assertTrue(it.updatesChecked, "${it.id} in a declaring-only configuration must agree with its module's check, which didn't fail")
        }
    }

    @Test
    fun `a report scoped to a declaring-only configuration marks nothing skipped`() = runTest(timeout = 180.seconds) {
        val declaring = report(configuration = "implementation").getValue("implementation")

        assertEquals(setOf("present", "missing"), declaring.keys)
        declaring.values.forEach { assertTrue(it.updatesChecked, "${it.id} was never checked, so it must not be marked skipped") }
    }

    /** The test modules of each configuration, by name. */
    private suspend fun report(configuration: String?): Map<String, Map<String, GradleDependency>> {
        val report = with(ProgressReporter.PRINTLN) {
            service.getDependencies(
                GradleProjectRoot(project.pathString()),
                options = DependencyRequestOptions(configuration = configuration, checkUpdates = true)
            )
        }
        return report.projects.flatMap { it.configurations }.associate { config ->
            config.name to config.dependencies.filter { it.group == GROUP }.associateBy { it.name }
        }
    }

    private companion object {
        const val GROUP = "com.example.unchecked"
    }
}
