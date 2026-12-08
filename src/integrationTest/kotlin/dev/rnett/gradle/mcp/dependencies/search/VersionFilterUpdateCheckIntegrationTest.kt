package dev.rnett.gradle.mcp.dependencies.search

import dev.rnett.gradle.mcp.PRINTLN
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.dependencies.DefaultGradleDependencyService
import dev.rnett.gradle.mcp.dependencies.DependencyRequestOptions
import dev.rnett.gradle.mcp.dependencies.GradleDependencyService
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

/** Update checks with a version filter, against a Maven repository written into the test project. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VersionFilterUpdateCheckIntegrationTest {

    private lateinit var provider: GradleProvider
    private lateinit var service: GradleDependencyService
    private lateinit var project: GradleProjectFixture

    @BeforeAll
    fun setupAll() {
        provider = DefaultGradleProvider(buildManager = BuildManager()).withTestGradleDefaults()
        service = DefaultGradleDependencyService(provider)
        project = testGradleProject {
            useKotlinDsl(true)
            mavenModule("repo", GROUP, "has-match", listOf("1.0.0", "2.0.0"))
            mavenModule("repo", GROUP, "no-match", listOf("1.0.0", "1.1.0"))
            buildScript(
                """
                plugins { id("java") }
                repositories { maven { url = uri("repo") } }
                dependencies {
                    implementation("$GROUP:has-match:1.0.0")
                    implementation("$GROUP:no-match:1.0.0")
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
    fun `a dependency with no version matching the filter was checked, so it is left out rather than marked skipped`() = runTest(timeout = 180.seconds) {
        val report = with(ProgressReporter.PRINTLN) {
            service.getDependencies(
                GradleProjectRoot(project.pathString()),
                options = DependencyRequestOptions(configuration = "compileClasspath", checkUpdates = true, versionFilter = "^2\\..*")
            )
        }

        val byName = report.projects.flatMap { it.configurations }.flatMap { it.dependencies }.filter { it.group == GROUP }.associateBy { it.name }
        assertEquals(setOf("has-match"), byName.keys, "Only the dependency with a matching version should be kept")
        assertEquals("2.0.0", byName.getValue("has-match").latestVersion)
        assertTrue(report.projects.all { "$GROUP:no-match" !in it.updateCheckFailures }, "Finding no matching version isn't a failed check. Failures: ${report.projects.map { it.updateCheckFailures }}")
    }

    private companion object {
        const val GROUP = "com.example.versionfilter"
    }
}
