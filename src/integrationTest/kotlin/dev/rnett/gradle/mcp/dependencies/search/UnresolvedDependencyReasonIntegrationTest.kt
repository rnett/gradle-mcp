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
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * A project's only repository is on a closed local port, so its one dependency doesn't resolve: Gradle's failure names the module,
 * and its causes hold the repository's URL and the connection error.
 */
class UnresolvedDependencyReasonIntegrationTest : BaseMcpServerTest() {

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
    fun `an unresolved dependency shows Gradle's reason with its causes`() = runTest(timeout = 5.minutes) {
        val result = server.client.callTool(
            ToolNames.INSPECT_DEPENDENCIES,
            buildJsonObject {
                put("projectRoot", project.value.pathString())
                put("configuration", "compileClasspath")
            }
        )
        val text = (result.content.first() as TextContent).text
        assertFalse(result.isError == true, "Output:\n$text")

        assertTrue(text.contains("- UNRESOLVED:$MODULE:1.0.0 (Could not resolve $MODULE:1.0.0.)\n"), "The first line should stay on the dependency. Output:\n$text")
        assertTrue(text.contains("127.0.0.1:$closedPort"), "The repository's address should be given. Output:\n$text")
        assertTrue(text.contains("Connection refused"), "The connection error should be given. Output:\n$text")
    }

    companion object {
        private const val MODULE = "com.example.unresolveddep:missing"

        private val closedPort: Int by lazy { ServerSocket(0).use { it.localPort } }

        private val project: Lazy<GradleProjectFixture> = lazy {
            testGradleProject {
                useKotlinDsl(true)
                buildScript(
                    """
                    plugins { id("java") }
                    repositories {
                        maven {
                            url = uri("http://127.0.0.1:$closedPort/")
                            isAllowInsecureProtocol = true
                        }
                    }
                    dependencies { implementation("$MODULE:1.0.0") }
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
