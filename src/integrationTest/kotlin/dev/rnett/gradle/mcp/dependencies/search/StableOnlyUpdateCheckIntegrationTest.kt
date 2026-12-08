package dev.rnett.gradle.mcp.dependencies.search

import dev.rnett.gradle.mcp.PRINTLN
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.dependencies.DefaultGradleDependencyService
import dev.rnett.gradle.mcp.dependencies.DependencyRequestOptions
import dev.rnett.gradle.mcp.dependencies.GradleDependencyService
import dev.rnett.gradle.mcp.dependencies.model.GradleDependency
import dev.rnett.gradle.mcp.fixtures.gradle.GradleProjectBuilder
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
 * Update checks with stable-only on, against a Maven repository written into the test project,
 * since Maven Central's current releases don't exercise these version spellings.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StableOnlyUpdateCheckIntegrationTest {

    private lateinit var provider: GradleProvider
    private lateinit var service: GradleDependencyService
    private lateinit var project: GradleProjectFixture

    private val newerPreReleases = listOf(
        "3.0.0-alpha01", "3.0.0-beta-1", "3.0.0-M1", "3.0.0.CR1", "3.0.0-RC2", "3.0.0rc2", "3.0.0b2",
        "3.0.0-preview.1", "3.0.0-SNAPSHOT", "3.0.0-dev-1234", "3.0.0-eap-12", "3.0.0-ea+12"
    )

    // Each stable release spells a word containing letters the old substring rule took for a pre-release.
    private val stableReleasesWithMarkerLetters = mapOf(
        "native-mt" to "2.0.0-native-mt",
        "release-train" to "2.0.0.SR7",
        "spring-style" to "2.0.0-RELEASE",
        "android" to "2.0.0-android",
        "hibernate-style" to "2.0.0.Final",
        "guava-style" to "2.0.0-jre",
        "lone-letter" to "2.0.0a",
    )

    private val preReleaseInUse = mapOf(
        // Only pre-releases exist: the one in use is the latest.
        "pre-only" to Module("1.0.0-alpha01", listOf("1.0.0-alpha01", "1.0.0-alpha02")),
        // An older stable release and a newer pre-release: neither is offered.
        "pre-over-stable" to Module("1.4.0-alpha05", listOf("1.3.1", "1.4.0-alpha05", "1.4.0-beta01")),
        // A newer stable release is offered.
        "pre-then-stable" to Module("1.4.0-alpha05", listOf("1.3.1", "1.4.0-alpha05", "1.4.0", "1.5.0-beta01")),
    )

    private data class Module(val inUse: String, val versions: List<String>)

    @BeforeAll
    fun setupAll() {
        provider = DefaultGradleProvider(buildManager = BuildManager()).withTestGradleDefaults()
        service = DefaultGradleDependencyService(provider)

        val modules = stableReleasesWithMarkerLetters.mapValues { (_, stable) -> Module("1.0.0", listOf("1.0.0", stable) + newerPreReleases) } + preReleaseInUse

        project = testGradleProject {
            useKotlinDsl(true)
            modules.forEach { (name, module) -> mavenModule(name, module.versions) }
            buildScript(
                """
                plugins { id("java") }
                repositories { maven { url = uri("repo") } }
                dependencies {
                ${modules.entries.joinToString("\n") { (name, module) -> "    implementation(\"$GROUP:$name:${module.inUse}\")" }}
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
    fun `stable-only offers the newest stable release whatever letters it spells and passes over every pre-release`() = runTest(timeout = 180.seconds) {
        val deps = stableOnlyReport()

        stableReleasesWithMarkerLetters.forEach { (name, stable) ->
            val dep = deps.getValue(name)
            assertEquals(stable, dep.latestVersion, "Latest stable version of $name")
        }
    }

    @Test
    fun `stable-only keeps a pre-release in use instead of offering a downgrade or skipping the check`() = runTest(timeout = 180.seconds) {
        val deps = stableOnlyReport()

        listOf("pre-only", "pre-over-stable").forEach { name ->
            val dep = deps.getValue(name)
            assertEquals(dep.version, dep.latestVersion, "$name should have no update")
            assertTrue(dep.updatesChecked, "$name's check succeeded, so it must not be marked as skipped")
        }
        assertEquals("1.4.0", deps.getValue("pre-then-stable").latestVersion, "A newer stable release should be offered over the pre-release in use")
    }

    private suspend fun stableOnlyReport(): Map<String, GradleDependency> {
        val report = with(ProgressReporter.PRINTLN) {
            service.getDependencies(
                GradleProjectRoot(project.pathString()),
                options = DependencyRequestOptions(configuration = "compileClasspath", checkUpdates = true, stableOnly = true)
            )
        }
        val byName = report.projects.flatMap { it.configurations }.flatMap { it.dependencies }.filter { it.group == GROUP }.associateBy { it.name }
        assertEquals(stableReleasesWithMarkerLetters.keys + preReleaseInUse.keys, byName.keys, "Every test module should be in the report")
        return byName
    }

    private fun GradleProjectBuilder.mavenModule(name: String, versions: List<String>) {
        val dir = "repo/${GROUP.replace('.', '/')}/$name"
        file(
            "$dir/maven-metadata.xml",
            """
            <metadata>
              <groupId>$GROUP</groupId>
              <artifactId>$name</artifactId>
              <versioning>
                <versions>
            ${versions.joinToString("\n") { "      <version>$it</version>" }}
                </versions>
              </versioning>
            </metadata>
            """.trimIndent()
        )
        versions.forEach { version ->
            file(
                "$dir/$version/$name-$version.pom",
                """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>$GROUP</groupId>
                  <artifactId>$name</artifactId>
                  <version>$version</version>
                  <packaging>pom</packaging>
                </project>
                """.trimIndent()
            )
        }
    }

    private companion object {
        const val GROUP = "com.example.stableonly"
    }
}
