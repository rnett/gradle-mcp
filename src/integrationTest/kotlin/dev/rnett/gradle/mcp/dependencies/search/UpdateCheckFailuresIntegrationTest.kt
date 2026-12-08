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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.koin.core.module.Module
import org.koin.core.scope.Scope
import org.koin.dsl.module
import java.net.ServerSocket
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * A project resolves from a local repository, with a second repository on a closed local port after it: resolution never reaches
 * the second, but every update check lists versions from both, so each check fails and Gradle disables the closed repository after the first.
 */
class UpdateCheckFailuresIntegrationTest : BaseMcpServerTest() {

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
    fun `updates only gives the closed repository's error once and the disabled line`() = runTest(timeout = 5.minutes) {
        val result = server.client.callTool(
            ToolNames.INSPECT_DEPENDENCIES,
            buildJsonObject {
                put("projectRoot", project.value.pathString())
                put("configuration", "compileClasspath")
                put("updatesOnly", true)
            }
        )
        val text = (result.content.first() as TextContent).text
        assertFalse(result.isError == true, "Output:\n$text")

        assertTrue(text.startsWith("No dependency updates found.\nUpdate checks failed for 3 dependencies. Gradle's reasons:\n"), "Output:\n$text")
        assertTrue(text.contains("Connection refused"), "The real error should be given. Output:\n$text")
        assertEquals(1, Regex("Could not GET").findAll(text).count(), "The real error should be given once. Output:\n$text")
        assertEquals(1, Regex("Repository Closed is disabled due to earlier error below:").findAll(text).count(), "Output:\n$text")
        listOf("a", "b", "c").forEach {
            assertTrue(text.contains("- $GROUP:$it: 1.0.0 [UPDATE CHECK SKIPPED]\n"), "Output:\n$text")
        }
    }

    @Test
    fun `a version filter keeps a dependency whose check failed`() = runTest(timeout = 5.minutes) {
        val result = server.client.callTool(
            ToolNames.INSPECT_DEPENDENCIES,
            buildJsonObject {
                put("projectRoot", project.value.pathString())
                put("configuration", "compileClasspath")
                put("updatesOnly", true)
                put("versionFilter", "^2\\..*")
            }
        )
        val text = (result.content.first() as TextContent).text
        assertFalse(result.isError == true, "Output:\n$text")

        assertTrue(text.contains("Update checks failed for 3 dependencies."), "Output:\n$text")
        listOf("a", "b", "c").forEach {
            assertTrue(text.contains("- $GROUP:$it: 1.0.0 [UPDATE CHECK SKIPPED]\n"), "Output:\n$text")
        }
    }

    @Test
    fun `a declaring configuration's entry agrees with its module's failed check`() = runTest(timeout = 5.minutes) {
        val result = server.client.callTool(
            ToolNames.INSPECT_DEPENDENCIES,
            buildJsonObject {
                put("projectRoot", project.value.pathString())
                put("checkUpdates", true)
            }
        )
        val text = (result.content.first() as TextContent).text
        assertFalse(result.isError == true, "Output:\n$text")

        listOf("a", "b", "c").forEach {
            assertTrue(text.contains("- UNRESOLVED:$GROUP:$it [UPDATE CHECK SKIPPED]"), "Output:\n$text")
        }
        assertFalse(text.contains("(was null"), "Output:\n$text")
    }

    companion object {
        private const val GROUP = "com.example.failedcheck"

        private val project: Lazy<GradleProjectFixture> = lazy {
            val closedPort = ServerSocket(0).use { it.localPort }
            testGradleProject {
                useKotlinDsl(true)
                listOf("a", "b", "c").forEach { mavenModule("repo", GROUP, it, listOf("1.0.0")) }
                buildScript(
                    """
                    plugins { id("java") }
                    repositories {
                        maven { url = uri("repo") }
                        maven {
                            name = "Closed"
                            url = uri("http://127.0.0.1:$closedPort/")
                            isAllowInsecureProtocol = true
                        }
                    }
                    dependencies {
                        implementation("$GROUP:a:1.0.0")
                        implementation("$GROUP:b:1.0.0")
                        implementation("$GROUP:c:1.0.0")
                    }
                    """.trimIndent()
                )
            }
        }

        private val sharedComponents: Lazy<SharedComponents> = lazy { SharedComponents() }

        @JvmStatic
        @AfterAll
        fun closeShared() {
            if (sharedComponents.isInitialized()) sharedComponents.value.close()
            if (project.isInitialized()) project.value.close()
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
