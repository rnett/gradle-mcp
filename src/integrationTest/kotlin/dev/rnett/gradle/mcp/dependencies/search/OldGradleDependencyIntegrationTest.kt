package dev.rnett.gradle.mcp.dependencies.search

import dev.rnett.gradle.mcp.PRINTLN
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.TestFixturesBuildConfig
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
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.seconds

/**
 * The report's init script compiles against the project's own Gradle, so it must keep working on versions older than the
 * one the server builds with: `ProjectDependency.getPath` only exists from Gradle 8.11.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OldGradleDependencyIntegrationTest {

    private lateinit var provider: GradleProvider
    private lateinit var service: GradleDependencyService
    private lateinit var project: GradleProjectFixture

    @BeforeAll
    fun setupAll() {
        provider = DefaultGradleProvider(buildManager = BuildManager()).withTestGradleDefaults()
        service = DefaultGradleDependencyService(provider)
        project = testGradleProject {
            gradleVersion("8.10")
            settings(
                """
                rootProject.name = "root"
                include("lib")
                """.trimIndent()
            )
            subproject(
                "lib", buildScript = """
                plugins { id("java-library") }
                repositories { mavenCentral() }
                dependencies {
                    api("org.slf4j:slf4j-api:${TestFixturesBuildConfig.SLF4J_VERSION}")
                }
                """.trimIndent()
            )
            buildScript(
                """
                plugins { id("java") }
                repositories { mavenCentral() }
                dependencies {
                    implementation(project(":lib"))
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
    fun `reports a project dependency on Gradle 8_10`() = runTest(timeout = 300.seconds) {
        val report = with(ProgressReporter.PRINTLN) {
            service.getDependencies(
                GradleProjectRoot(project.pathString()),
                projectPath = ":",
                options = DependencyRequestOptions(configuration = "compileClasspath", onlyDirect = true)
            )
        }

        val root = report.projects.find { it.path == ":" }
        assertNotNull(root)
        val compileClasspath = root.configurations.find { it.name == "compileClasspath" }
        assertNotNull(compileClasspath)
        val lib = compileClasspath.dependencies.find { it.id.contains(":lib") }
        assertNotNull(lib, "The :lib project dependency should be reported. Dependencies: ${compileClasspath.dependencies.map { it.id }}")
        assertEquals("implementation", lib.fromConfiguration, "The :lib dependency should be traced to the configuration that declares it")
    }
}
