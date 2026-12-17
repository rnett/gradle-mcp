package dev.rnett.gradle.mcp

import dev.rnett.gradle.mcp.dependencies.search.ParserDownloader
import dev.rnett.gradle.mcp.gradle.BundledJarProvider
import dev.rnett.gradle.mcp.gradle.InitScriptProvider
import dev.rnett.gradle.mcp.gradle.build.BuildExecutionService
import dev.rnett.gradle.mcp.gradle.build.DefaultBuildExecutionService
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import io.ktor.server.config.MapApplicationConfig
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.koin.core.KoinApplication
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.dsl.onClose
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DIServerFilesTest {

    @TempDir
    lateinit var tempDir: Path

    private val environment by lazy { GradleMcpEnvironment(tempDir) }

    private val koinApp: KoinApplication by lazy {
        koinApplication {
            allowOverride(true)
            modules(
                DI.createModule(MapApplicationConfig()),
                module {
                    single { environment }
                    // ParserDownloader fetches its manifest as soon as it's built.
                    single { HttpClient(MockEngine { respondError(HttpStatusCode.NotFound) }) } onClose { it?.close() }
                }
            )
        }
    }

    @AfterEach
    fun close() {
        koinApp.close()
    }

    @Test
    fun `builds extract init scripts into the environment's init-scripts folder`() {
        val buildExecutionService = koinApp.koin.get<BuildExecutionService>()
        val initScriptProvider = koinApp.koin.get<InitScriptProvider>()

        val usedProvider = DefaultBuildExecutionService::class.java.getDeclaredField("initScriptProvider")
            .apply { isAccessible = true }
            .get(buildExecutionService)
        assertSame(initScriptProvider, usedProvider)
        assertEquals(environment.initScriptsDir, initScriptProvider.extractInitScripts(listOf("task-out")).single().parent)
    }

    @Test
    fun `parser libraries are kept under the environment's cache folder`() {
        val parserLibsDir = ParserDownloader::class.java.getDeclaredField("cacheDir")
            .apply { isAccessible = true }
            .get(koinApp.koin.get<ParserDownloader>()) as Path

        assertEquals(environment.parserLibsDir(BuildConfig.TREE_SITTER_LANGUAGE_PACK_VERSION), parserLibsDir)
        assertTrue(parserLibsDir.startsWith(environment.cacheDir))
    }

    @Test
    fun `bundled jars are extracted into the environment's jars folder`() {
        val jar = koinApp.koin.get<BundledJarProvider>().extractJar("init-scripts/repl-env.init.gradle.kts")

        assertEquals(environment.jarsDir, jar.parent)
    }
}
