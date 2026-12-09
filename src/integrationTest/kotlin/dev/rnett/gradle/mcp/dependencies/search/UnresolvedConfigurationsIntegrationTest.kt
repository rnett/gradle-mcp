package dev.rnett.gradle.mcp.dependencies.search

import dev.rnett.gradle.mcp.DI
import dev.rnett.gradle.mcp.dependencies.DefaultGradleDependencyService
import dev.rnett.gradle.mcp.dependencies.GradleDependencyService
import dev.rnett.gradle.mcp.fixtures.gradle.GradleProjectFixture
import dev.rnett.gradle.mcp.fixtures.gradle.testGradleProject
import dev.rnett.gradle.mcp.fixtures.gradle.withTestGradleDefaults
import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import dev.rnett.gradle.mcp.fixtures.mcp.McpServerFixture
import dev.rnett.gradle.mcp.gradle.BuildManager
import dev.rnett.gradle.mcp.gradle.DefaultGradleProvider
import dev.rnett.gradle.mcp.gradle.GradleProvider
import dev.rnett.gradle.mcp.tools.GradleBuildLookupTools
import dev.rnett.gradle.mcp.tools.GradleExecutionTools
import dev.rnett.gradle.mcp.tools.ToolNames
import dev.rnett.gradle.mcp.tools.dependencies.GradleDependencyTools
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.koin.core.module.Module
import org.koin.core.scope.Scope
import org.koin.dsl.module
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * A project configuration (strict dependency locking with no lock state) and a build-classpath configuration
 * (a `withDependencies` action that throws a two-line message holding a Windows path) fail to resolve as a whole.
 * The report names each with Gradle's reason and carries on with the rest.
 */
class UnresolvedConfigurationsIntegrationTest : BaseMcpServerTest() {

    override fun Scope.createProvider(): GradleProvider = sharedComponents.value.provider

    override fun createTestModule(): Module = module {
        single { sharedComponents.value.buildManager }
        single<GradleDependencyService> { sharedComponents.value.dependencyService }
        single { GradleDependencyTools(get()) }
    }

    override fun createTestModules(): List<Module> = listOf(super.createTestModule(), createTestModule())

    override fun createFixture(): McpServerFixture = McpServerFixture(
        koinModules = listOf(DI.createModule(createTestConfig())) + createTestModules(),
        excludeFromClose = setOf(GradleExecutionTools::class, GradleBuildLookupTools::class)
    )

    @Test
    fun `the report names each configuration that couldn't be resolved with Gradle's reason and keeps the rest`() = runTest(timeout = 5.minutes) {
        val (lockedError, locked) = inspect(lockedProject) { }
        assertFalse(lockedError, "The call should succeed. Output:\n$locked")
        assertTrue(
            Regex("""  Configuration: locked\n    Extends from: implementation\n    Couldn't be resolved: .*does not have lock state.*\n      Try: """).containsMatchIn(locked),
            "The locked configuration should show the cause of the failure and Gradle's hints. Output:\n$locked"
        )
        assertFalse(locked.contains("Could not resolve all dependencies for configuration"), "The reason should be the causes, not the wrapper. Output:\n$locked")
        assertTrue(locked.contains("- $GROUP:lib:1.0.0"), "Other configurations should keep their dependencies. Output:\n$locked")

        val (buildscriptError, buildscript) = inspect(buildscriptProject) { }
        assertFalse(buildscriptError, "The call should succeed. Output:\n$buildscript")
        assertTrue(
            buildscript.contains("  Configuration: buildscript:extra\n    Couldn't be resolved: $EXTRA_FIRST_LINE\n      $EXTRA_SECOND_LINE\n"),
            "The build-classpath configuration should show every line of its reason. Output:\n$buildscript"
        )
        assertTrue(buildscript.contains("- $GROUP:lib:1.0.0"), "Other configurations should keep their dependencies. Output:\n$buildscript")
    }

    @Test
    fun `updates only names each configuration that couldn't be resolved as not checked`() = runTest(timeout = 5.minutes) {
        val (withUpdatesError, withUpdates) = inspect(lockedProject) { put("updatesOnly", true) }
        assertFalse(withUpdatesError, "Output:\n$withUpdates")
        assertTrue(withUpdates.startsWith("Available Dependency Updates:\nNot checked: :locked couldn't be resolved: "), "Output:\n$withUpdates")
        assertTrue(withUpdates.contains("- $GROUP:lib: 1.0.0 → 2.0.0"), "Output:\n$withUpdates")

        val (withoutUpdatesError, withoutUpdates) = inspect(lockedProject) {
            put("updatesOnly", true)
            put("versionFilter", "^1\\.0\\.0$")
        }
        assertFalse(withoutUpdatesError, "Output:\n$withoutUpdates")
        assertTrue(withoutUpdates.startsWith("No dependency updates found.\nNot checked: :locked couldn't be resolved: "), "Output:\n$withoutUpdates")

        val (buildscriptError, buildscript) = inspect(buildscriptProject) { put("updatesOnly", true) }
        assertFalse(buildscriptError, "Output:\n$buildscript")
        assertTrue(
            buildscript.contains("Not checked: :buildscript:extra couldn't be resolved: $EXTRA_FIRST_LINE\n  $EXTRA_SECOND_LINE"),
            "Output:\n$buildscript"
        )

        val (buildscriptWithoutUpdatesError, buildscriptWithoutUpdates) = inspect(buildscriptProject) {
            put("updatesOnly", true)
            put("versionFilter", "^1\\.0\\.0$")
        }
        assertFalse(buildscriptWithoutUpdatesError, "Output:\n$buildscriptWithoutUpdates")
        assertTrue(
            buildscriptWithoutUpdates.startsWith("No dependency updates found.\nNot checked: :buildscript:extra couldn't be resolved: $EXTRA_FIRST_LINE\n  $EXTRA_SECOND_LINE"),
            "Output:\n$buildscriptWithoutUpdates"
        )
    }

    @Test
    fun `a dependency filter that matches nothing names the configurations it couldn't search`() = runTest(timeout = 5.minutes) {
        val (lockedError, locked) = inspect(lockedProject) { put("dependency", "^no\\.such:.*") }
        assertTrue(lockedError, "A filter matching nothing should fail the call. Output:\n$locked")
        assertTrue(locked.contains("matched none of the direct dependencies in project ':'. Set `onlyDirect` to false to search the full tree. These configurations couldn't be resolved, so they weren't searched:\n- locked: "), "Output:\n$locked")

        val (buildscriptError, buildscript) = inspect(buildscriptProject) { put("dependency", "^no\\.such:.*") }
        assertTrue(buildscriptError, "A filter matching nothing should fail the call. Output:\n$buildscript")
        assertTrue(buildscript.contains("- buildscript:extra: $EXTRA_FIRST_LINE\n  $EXTRA_SECOND_LINE"), "Output:\n$buildscript")
    }

    private suspend fun inspect(project: Lazy<GradleProjectFixture>, args: JsonObjectBuilder.() -> Unit): Pair<Boolean, String> {
        val result = server.client.callTool(
            ToolNames.INSPECT_DEPENDENCIES,
            buildJsonObject {
                put("projectRoot", project.value.pathString())
                args()
            }
        )
        return (result.isError == true) to (result.content.first() as TextContent).text
    }

    companion object {
        private const val GROUP = "com.example.unresolved"
        private const val EXTRA_FIRST_LINE = "Extra classpath failed at C:\\Users\\example\\plugins"
        private const val EXTRA_SECOND_LINE = "second line of the reason"

        private val lockedProject: Lazy<GradleProjectFixture> = lazy {
            testGradleProject {
                useKotlinDsl(true)
                mavenModule("repo", GROUP, "lib", listOf("1.0.0", "2.0.0"))
                buildScript(
                    """
                    plugins { id("java") }
                    repositories { maven { url = uri("repo") } }
                    dependencyLocking { lockMode.set(LockMode.STRICT) }
                    configurations.create("locked") {
                        extendsFrom(configurations["implementation"])
                        resolutionStrategy.activateDependencyLocking()
                    }
                    dependencies { implementation("$GROUP:lib:1.0.0") }
                    """.trimIndent()
                )
            }
        }

        // Gradle resolves a build script's `classpath` before running it, so a failure there fails the build before any report.
        // Gradle 9 forbids adding build-classpath configurations, so this one runs on the last Gradle line that allows it.
        private val buildscriptProject: Lazy<GradleProjectFixture> = lazy {
            testGradleProject {
                gradleVersion("8.14.3")
                useKotlinDsl(true)
                mavenModule("repo", GROUP, "lib", listOf("1.0.0", "2.0.0"))
                buildScript(
                    """
                    buildscript {
                        configurations.create("extra") {
                            withDependencies { throw GradleException("Extra classpath failed at C:\\Users\\example\\plugins\nsecond line of the reason") }
                        }
                    }
                    plugins { id("java") }
                    repositories { maven { url = uri("repo") } }
                    dependencies { implementation("$GROUP:lib:1.0.0") }
                    """.trimIndent()
                )
            }
        }

        private val sharedComponents: Lazy<SharedComponents> = lazy { SharedComponents() }

        @JvmStatic
        @AfterAll
        fun closeShared() {
            if (sharedComponents.isInitialized()) sharedComponents.value.close()
            listOf(lockedProject, buildscriptProject).filter { it.isInitialized() }.forEach { it.value.close() }
        }
    }

    private class SharedComponents {
        val buildManager = BuildManager()
        val provider: GradleProvider = DefaultGradleProvider(buildManager = buildManager).withTestGradleDefaults()
        val dependencyService: GradleDependencyService = DefaultGradleDependencyService(provider)

        fun close() {
            provider.close()
            buildManager.close()
        }
    }
}
