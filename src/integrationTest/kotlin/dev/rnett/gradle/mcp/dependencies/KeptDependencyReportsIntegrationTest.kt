package dev.rnett.gradle.mcp.dependencies

import dev.rnett.gradle.mcp.PRINTLN
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.TestFixturesBuildConfig
import dev.rnett.gradle.mcp.dependencies.model.GradleDependencyReport
import dev.rnett.gradle.mcp.fixtures.gradle.GradleProjectBuilder
import dev.rnett.gradle.mcp.fixtures.gradle.GradleProjectFixture
import dev.rnett.gradle.mcp.fixtures.gradle.testGradleProject
import dev.rnett.gradle.mcp.fixtures.gradle.withTestGradleDefaults
import dev.rnett.gradle.mcp.gradle.BuildManager
import dev.rnett.gradle.mcp.gradle.DefaultGradleProvider
import dev.rnett.gradle.mcp.gradle.GradleProjectRoot
import dev.rnett.gradle.mcp.gradle.GradleProvider
import dev.rnett.gradle.mcp.gradle.build.BoundedWait
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * A kept report answers a narrower question exactly as a run of that question would, without starting a build,
 * and leaves to Gradle every question it can't answer that way.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class KeptDependencyReportsIntegrationTest {

    private lateinit var buildManager: BuildManager
    private lateinit var provider: GradleProvider
    private lateinit var service: GradleDependencyService
    private lateinit var project: GradleProjectFixture
    private lateinit var editedDir: Path

    @BeforeAll
    fun setupAll() {
        buildManager = BuildManager()
        provider = DefaultGradleProvider(buildManager = buildManager).withTestGradleDefaults()
        service = DefaultGradleDependencyService(provider)
        project = testGradleProject { multiProjectBuild() }
        // Edited by its test, so it isn't the shared fixture directory.
        editedDir = createTempDirectory("kept-dependency-reports")
        GradleProjectBuilder().apply { editableBuild() }.build(editedDir)
    }

    @AfterAll
    fun cleanupAll() {
        provider.close()
        buildManager.close()
        project.close()
        editedDir.toFile().deleteRecursively()
    }

    private val root get() = GradleProjectRoot(project.pathString())

    private fun builds() = buildManager.latestFinished(Int.MAX_VALUE).size

    // As inspect_dependencies asks.
    private fun question(
        onlyDirect: Boolean = true,
        configuration: String? = null,
        sourceSet: String? = null,
        dependency: String? = null,
        versionFilter: String? = null,
        checkUpdates: Boolean = false,
        includeConsumers: Boolean = false,
        excludeBuildscript: Boolean = false,
        fresh: Boolean = false
    ) = DependencyRequestOptions(
        configuration = configuration, sourceSet = sourceSet, dependency = dependency, checkUpdates = checkUpdates, versionFilter = versionFilter,
        onlyDirect = onlyDirect, includeConsumers = includeConsumers, excludeBuildscript = excludeBuildscript, fresh = fresh,
        skipUnmatchedProjects = true, detectJdk = false
    )

    private suspend fun KeptDependencyReports.ask(
        projectPath: String?,
        options: DependencyRequestOptions,
        projectRoot: GradleProjectRoot = root,
        isLaterPage: Boolean = false
    ): KeptDependencyReports.Answer =
        with(ProgressReporter.PRINTLN) {
            val run = answer(projectRoot, projectPath, options, projectPath to options.copy(fresh = false), isLaterPage, handOffAfter = null)
            assertIs<BoundedWait.Finished<KeptDependencyReports.Answer>>(run).value
        }

    /** What a run of the question itself gives, from a store with nothing kept. */
    private suspend fun freshAnswer(projectPath: String?, options: DependencyRequestOptions): GradleDependencyReport =
        KeptDependencyReports(service).ask(projectPath, options).report

    private suspend fun assertAnsweredLikeARun(kept: KeptDependencyReports, projectPath: String?, options: DependencyRequestOptions) {
        val before = builds()
        val answer = kept.ask(projectPath, options)
        assertEquals(before, builds(), "The kept report should answer $projectPath $options without a build")
        assertNotNull(answer.keptReportStartedAt, "The answer should come from the kept report")
        assertTrue(
            answer.report.projects.any { project -> project.configurations.any { it.dependencies.isNotEmpty() || it.resolutionFailure != null } },
            "The answer to $projectPath $options should show something to compare: ${answer.report}"
        )
        assertEquals(freshAnswer(projectPath, options), answer.report, "The kept report's answer to $projectPath $options should be a run's")
    }

    @Test
    fun `a report across the build answers narrower questions as their own runs would`() = runTest(timeout = 15.minutes) {
        val kept = KeptDependencyReports(service)
        assertNull(kept.ask(null, question(onlyDirect = false)).keptReportStartedAt)

        assertAnsweredLikeARun(kept, ":lib", question(onlyDirect = false))
        assertAnsweredLikeARun(kept, ":", question(onlyDirect = false, configuration = "runtimeClasspath"))
        assertAnsweredLikeARun(kept, ":kjvm", question(onlyDirect = false, sourceSet = "main"))
        assertAnsweredLikeARun(kept, ":", question(onlyDirect = false, excludeBuildscript = true))
        assertAnsweredLikeARun(kept, null, question(dependency = "$GROUP:base:.*"))
        assertAnsweredLikeARun(kept, null, question(onlyDirect = false, dependency = "$GROUP:base:.*"))
        assertAnsweredLikeARun(kept, ":", question(onlyDirect = false, versionFilter = "1\\..*"))
        assertAnsweredLikeARun(kept, ":", question(onlyDirect = false, includeConsumers = true))
        assertAnsweredLikeARun(kept, ":", question(configuration = "locked"))
    }

    @Test
    fun `a report with an update check answers a plain question without its update data`() = runTest(timeout = 10.minutes) {
        val kept = KeptDependencyReports(service)
        // `mid` 1.0 has an update to 2.0, which the version filter would drop if the update data stayed.
        kept.ask(":lib", question(checkUpdates = true))
        assertAnsweredLikeARun(kept, ":lib", question(versionFilter = "1\\..*"))
    }

    @Test
    fun `questions a kept report can't answer run Gradle and give its message`() = runTest(timeout = 10.minutes) {
        val kept = KeptDependencyReports(service)
        kept.ask(null, question(onlyDirect = false))
        val acrossTheBuildWithFilter = KeptDependencyReports(service)
        // Only the root project uses `top`, so the report across the build leaves the others out.
        assertEquals(listOf(":"), acrossTheBuildWithFilter.ask(null, question(dependency = "$GROUP:top:.*")).report.projects.map { it.path })

        suspend fun assertRunsGradleWithItsMessage(store: KeptDependencyReports, projectPath: String?, options: DependencyRequestOptions, message: String) {
            val before = builds()
            val kept = assertFailsWith<Exception> { store.ask(projectPath, options) }
            assertEquals(before + 1, builds(), "Gradle should run for $projectPath $options")
            val fresh = assertFailsWith<Exception> { freshAnswer(projectPath, options) }
            assertEquals(fresh.message, kept.message)
            assertTrue(kept.message.orEmpty().contains(message), "Expected the init script's message, got: ${kept.message}")
        }

        assertRunsGradleWithItsMessage(kept, ":", question(dependency = "no\\.such:.*"), "Dependency filter 'no\\.such:.*' matched none of the direct dependencies in project ':'")
        assertRunsGradleWithItsMessage(kept, ":", question(configuration = "missing"), "Configuration 'missing' not found in project ':'")
        assertRunsGradleWithItsMessage(acrossTheBuildWithFilter, ":lib", question(dependency = "$GROUP:top:.*"), "matched none of the direct dependencies in project ':lib'")
    }

    @Test
    fun `update checks and fresh run Gradle, and a later page of an update question doesn't`() = runTest(timeout = 10.minutes) {
        val kept = KeptDependencyReports(service)
        val updates = question(checkUpdates = true)
        kept.ask(":lib", updates)
        var before = builds()
        assertNotNull(kept.ask(":lib", updates, isLaterPage = true).keptReportStartedAt)
        assertEquals(before, builds())

        assertNull(kept.ask(":lib", updates).keptReportStartedAt)
        assertEquals(before + 1, builds())

        before = builds()
        assertNull(kept.ask(":lib", question(fresh = true)).keptReportStartedAt)
        assertEquals(before + 1, builds())
    }

    @Test
    fun `editing the build's files runs Gradle and shows the change`() = runTest(timeout = 15.minutes) {
        val kept = KeptDependencyReports(service)
        val editedRoot = GradleProjectRoot(editedDir.toString())
        suspend fun ask(): KeptDependencyReports.Answer = kept.ask(":", question(), editedRoot)
        fun ids(answer: KeptDependencyReports.Answer) = answer.report.projects.single().configurations.flatMap { c -> c.dependencies.map { it.id } }.toSet()

        ask()
        assertNotNull(ask().keptReportStartedAt, "Nothing changed, so the kept report answers")

        editedDir.resolve("build.gradle.kts").writeText(EDITABLE_BUILD_SCRIPT + "\ndependencies { implementation(\"$GROUP:top:1.0\") }\n")
        assertTrue("$GROUP:top:1.0" in ids(ask().also { assertNull(it.keptReportStartedAt) }))

        editedDir.resolve("gradle/libs.versions.toml").writeText("[libraries]\nmid = \"$GROUP:mid:2.0\"\n")
        assertTrue("$GROUP:mid:2.0" in ids(ask().also { assertNull(it.keptReportStartedAt) }))

        editedDir.resolve("gradle.properties").writeText("baseVersion=2.0\n")
        assertTrue("$GROUP:base:2.0" in ids(ask().also { assertNull(it.keptReportStartedAt) }))

        editedDir.resolve("extra.gradle.kts").writeText("dependencies { \"implementation\"(\"$GROUP:other:1.0\") }\n")
        assertTrue("$GROUP:other:1.0" in ids(ask().also { assertNull(it.keptReportStartedAt) }))

        editedDir.resolve("buildSrc/build.gradle.kts").writeText("// edited\n")
        assertNull(ask().keptReportStartedAt, "An edit in buildSrc runs Gradle")

        editedDir.resolve("nested/build.gradle.kts").writeText("// edited\n")
        assertNull(ask().keptReportStartedAt, "An edit in a nested build runs Gradle")
        assertNotNull(ask().keptReportStartedAt)
    }

    private fun GradleProjectBuilder.localRepository() {
        pom("base", "1.0")
        pom("base", "2.0")
        pom("mid", "1.0", "base" to "1.0")
        pom("mid", "2.0", "base" to "1.0")
        pom("top", "1.0", "mid" to "1.0")
        pom("top", "2.0", "mid" to "2.0")
        pom("other", "1.0")
        listOf("base" to listOf("1.0", "2.0"), "mid" to listOf("1.0", "2.0"), "top" to listOf("1.0", "2.0"), "other" to listOf("1.0")).forEach { (name, versions) ->
            file(
                "repo/${GROUP.replace('.', '/')}/$name/maven-metadata.xml",
                "<metadata><groupId>$GROUP</groupId><artifactId>$name</artifactId><versioning><versions>" +
                    versions.joinToString("") { "<version>$it</version>" } + "</versions></versioning></metadata>"
            )
        }
    }

    private fun GradleProjectBuilder.pom(name: String, version: String, vararg dependencies: Pair<String, String>) {
        file(
            "repo/${GROUP.replace('.', '/')}/$name/$version/$name-$version.pom",
            """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>$GROUP</groupId>
              <artifactId>$name</artifactId>
              <version>$version</version>
              <packaging>pom</packaging>
              <dependencies>
            ${dependencies.joinToString("\n") { (dep, depVersion) -> "    <dependency><groupId>$GROUP</groupId><artifactId>$dep</artifactId><version>$depVersion</version></dependency>" }}
              </dependencies>
            </project>
            """.trimIndent()
        )
    }

    // A Kotlin/JVM project, a library a project depends on, plugins from the local repository, and a configuration Gradle can't resolve.
    private fun GradleProjectBuilder.multiProjectBuild() {
        useKotlinDsl(true)
        localRepository()
        settings("rootProject.name = \"kept\"\ninclude(\"lib\", \"kjvm\")")
        buildScript(
            """
            buildscript {
                repositories { maven { url = uri("repo") } }
                dependencies { classpath("$GROUP:base:1.0") }
            }
            plugins { id("java") }
            repositories { maven { url = uri("repo") } }
            dependencyLocking { lockMode.set(LockMode.STRICT) }
            configurations.create("locked") {
                extendsFrom(configurations["implementation"])
                resolutionStrategy.activateDependencyLocking()
            }
            dependencies {
                implementation(project(":lib"))
                implementation("$GROUP:top:1.0")
            }
            """.trimIndent()
        )
        subproject(
            "lib", buildScript = """
            plugins { id("java-library") }
            repositories { maven { url = uri(rootDir.resolve("repo")) } }
            dependencies { api("$GROUP:mid:1.0") }
            """.trimIndent()
        )
        subproject(
            "kjvm", buildScript = """
            plugins { id("org.jetbrains.kotlin.jvm") version "${TestFixturesBuildConfig.KOTLIN_VERSION}" }
            repositories {
                mavenCentral()
                maven { url = uri(rootDir.resolve("repo")) }
            }
            dependencies { implementation("$GROUP:base:1.0") }
            """.trimIndent()
        )
    }

    // A version catalog, a property, an optional script, buildSrc and a nested included build, each edited by the test.
    private fun GradleProjectBuilder.editableBuild() {
        useKotlinDsl(true)
        localRepository()
        settings("rootProject.name = \"edited\"")
        buildScript(EDITABLE_BUILD_SCRIPT)
        file("gradle.properties", "baseVersion=1.0\n")
        file("gradle/libs.versions.toml", "[libraries]\nmid = \"$GROUP:mid:1.0\"\n")
        file("buildSrc/build.gradle.kts", "")
        includeBuild("nested") { buildScript("") }
    }

    private companion object {
        const val GROUP = "com.example.kept"

        val EDITABLE_BUILD_SCRIPT = """
            plugins { id("java") }
            repositories { maven { url = uri("repo") } }
            dependencies {
                implementation(libs.mid)
                implementation("$GROUP:base:${'$'}{property("baseVersion")}")
            }
            if (file("extra.gradle.kts").exists()) apply(from = "extra.gradle.kts")
        """.trimIndent()
    }
}
