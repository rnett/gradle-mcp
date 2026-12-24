package dev.rnett.gradle.mcp

import dev.rnett.gradle.mcp.dependencies.DefaultGradleDependencyService
import dev.rnett.gradle.mcp.dependencies.DefaultGradleSourceService
import dev.rnett.gradle.mcp.dependencies.DefaultJdkSourceService
import dev.rnett.gradle.mcp.dependencies.DefaultSourceIndexService
import dev.rnett.gradle.mcp.dependencies.DefaultSourceStorageService
import dev.rnett.gradle.mcp.dependencies.DefaultSourcesService
import dev.rnett.gradle.mcp.dependencies.GradleDependencyService
import dev.rnett.gradle.mcp.dependencies.GradleSourceService
import dev.rnett.gradle.mcp.dependencies.JdkSourceService
import dev.rnett.gradle.mcp.dependencies.SourceIndexService
import dev.rnett.gradle.mcp.dependencies.SourceStorageService
import dev.rnett.gradle.mcp.dependencies.SourcesService
import dev.rnett.gradle.mcp.dependencies.gradle.DefaultDistributionDownloaderService
import dev.rnett.gradle.mcp.dependencies.gradle.DistributionDownloaderService
import dev.rnett.gradle.mcp.dependencies.gradle.docs.ContentExtractorService
import dev.rnett.gradle.mcp.dependencies.gradle.docs.DefaultContentExtractorService
import dev.rnett.gradle.mcp.dependencies.gradle.docs.DefaultGradleDocsIndexService
import dev.rnett.gradle.mcp.dependencies.gradle.docs.DefaultGradleDocsService
import dev.rnett.gradle.mcp.dependencies.gradle.docs.DefaultMarkdownService
import dev.rnett.gradle.mcp.dependencies.gradle.docs.GradleDocsIndexService
import dev.rnett.gradle.mcp.dependencies.gradle.docs.GradleDocsService
import dev.rnett.gradle.mcp.dependencies.gradle.docs.HtmlConverter
import dev.rnett.gradle.mcp.dependencies.gradle.docs.MarkdownService
import dev.rnett.gradle.mcp.dependencies.search.DeclarationSearch
import dev.rnett.gradle.mcp.dependencies.search.DefaultIndexService
import dev.rnett.gradle.mcp.dependencies.search.FullTextSearch
import dev.rnett.gradle.mcp.dependencies.search.GlobSearch
import dev.rnett.gradle.mcp.dependencies.search.IndexService
import dev.rnett.gradle.mcp.dependencies.search.ParserDownloader
import dev.rnett.gradle.mcp.dependencies.search.SearchProvider
import dev.rnett.gradle.mcp.dependencies.search.TreeSitterDeclarationExtractor
import dev.rnett.gradle.mcp.dependencies.search.TreeSitterLanguageProvider
import dev.rnett.gradle.mcp.gradle.BuildManager
import dev.rnett.gradle.mcp.gradle.BundledJarProvider
import dev.rnett.gradle.mcp.gradle.DefaultBundledJarProvider
import dev.rnett.gradle.mcp.gradle.DefaultGradleConnectionService
import dev.rnett.gradle.mcp.gradle.DefaultGradleProvider
import dev.rnett.gradle.mcp.gradle.DefaultInitScriptProvider
import dev.rnett.gradle.mcp.gradle.GradleConnectionService
import dev.rnett.gradle.mcp.gradle.GradleProvider
import dev.rnett.gradle.mcp.gradle.InitScriptProvider
import dev.rnett.gradle.mcp.gradle.build.BuildExecutionService
import dev.rnett.gradle.mcp.gradle.build.DaemonJvmSelector
import dev.rnett.gradle.mcp.gradle.build.DefaultBuildExecutionService
import dev.rnett.gradle.mcp.lucene.LuceneReaderCache
import dev.rnett.gradle.mcp.maven.DefaultDepsDevService
import dev.rnett.gradle.mcp.maven.DepsDevService
import dev.rnett.gradle.mcp.mcp.McpServerComponent
import dev.rnett.gradle.mcp.mcp.clientCallBound
import dev.rnett.gradle.mcp.repl.DefaultReplEnvironmentService
import dev.rnett.gradle.mcp.repl.DefaultReplManager
import dev.rnett.gradle.mcp.repl.ReplEnvironmentService
import dev.rnett.gradle.mcp.repl.ReplManager
import dev.rnett.gradle.mcp.tools.GradleBuildLookupTools
import dev.rnett.gradle.mcp.tools.GradleDocsTools
import dev.rnett.gradle.mcp.tools.GradleExecutionTools
import dev.rnett.gradle.mcp.tools.ReplTools
import dev.rnett.gradle.mcp.tools.latestGradleVersionSentence
import dev.rnett.gradle.mcp.tools.dependencies.DependencySearchTools
import dev.rnett.gradle.mcp.tools.dependencies.DependencySourceTools
import dev.rnett.gradle.mcp.tools.dependencies.GradleDependencyTools
import dev.rnett.gradle.mcp.tools.skills.InstalledSkillsCheck
import dev.rnett.gradle.mcp.tools.skills.SkillTools
import dev.rnett.gradle.mcp.utils.DefaultEnvProvider
import dev.rnett.gradle.mcp.utils.EnvProvider
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.config.ApplicationConfig
import io.ktor.server.config.getAs
import io.modelcontextprotocol.kotlin.sdk.ExperimentalMcpApi
import io.modelcontextprotocol.kotlin.sdk.types.EmptyJsonObject
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.SKILLS_EXTENSION_ID
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.bind
import org.koin.dsl.module
import org.koin.dsl.onClose
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration

object DI {
    val json = Json {
        isLenient = true
        coerceInputValues = true
        ignoreUnknownKeys = true
        encodeDefaults = true
        decodeEnumsCaseInsensitive = true
    }

    fun createHttpClient(json: Json = DI.json) = HttpClient {
        install(ContentNegotiation) {
            json(json)
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 300000
            connectTimeoutMillis = 30000
            socketTimeoutMillis = 300000
        }
    }

    object SearchProviderQualifiers {
        val DECLARATIONS = named("declarations")
        val FULL_TEXT = named("full-text")
        val GLOB = named("glob")
    }

    fun createModule(config: ApplicationConfig, sharedServer: Boolean = false): Module = module {
        single { config }
        single { json }
        single { DefaultInitScriptProvider(get<GradleMcpEnvironment>().initScriptsDir) } bind InitScriptProvider::class
        single { DefaultBundledJarProvider(get<GradleMcpEnvironment>().jarsDir) } bind BundledJarProvider::class
        single { createHttpClient(get()) } onClose { it?.close() }
        single { GradleMcpEnvironment.fromEnv() }
        single<EnvProvider> { DefaultEnvProvider }
        single<ReplManager> { DefaultReplManager(get()) } onClose { it?.close() }
        single<ReplEnvironmentService> { DefaultReplEnvironmentService(get()) }
        single<MarkdownService> { DefaultMarkdownService(get()) }
        single { HtmlConverter(get()) }
        single { LuceneReaderCache() } onClose { it?.close() }
        single<DistributionDownloaderService> { DefaultDistributionDownloaderService(get(), get()) }
        single<ContentExtractorService> { DefaultContentExtractorService(get(), get(), get()) }
        single<GradleDocsIndexService> { DefaultGradleDocsIndexService(get(), get(), get(), get()) }
        single<GradleVersionService> { DefaultGradleVersionService(get()) }
        single<GradleDocsService> { DefaultGradleDocsService(get(), get(), get(), get()).apply { startSweeping() } } onClose { it?.close() }
        single<GradleDependencyService> { DefaultGradleDependencyService(get()) }
        single<DepsDevService> { DefaultDepsDevService(get()) }

        single {
            val version = BuildConfig.TREE_SITTER_LANGUAGE_PACK_VERSION
            ParserDownloader(get(), version, get<GradleMcpEnvironment>().parserLibsDir(version))
        }
        single { TreeSitterLanguageProvider(get()) }
        single { TreeSitterDeclarationExtractor(get()) }
        single<SearchProvider>(SearchProviderQualifiers.DECLARATIONS) { DeclarationSearch(get()) }
        single<SearchProvider>(SearchProviderQualifiers.FULL_TEXT) { FullTextSearch() }
        single<SearchProvider>(SearchProviderQualifiers.GLOB) { GlobSearch() }

        single<IndexService> { DefaultIndexService(get(), getAll()) }
        single<SourceStorageService> { DefaultSourceStorageService(get()) }
        single<CoroutineDispatcher> { Dispatchers.IO }
        single<SourceIndexService> { DefaultSourceIndexService(get()) }
        single<SourcesService> { DefaultSourcesService(get(), get(), get(), get(), get()) }
        single<GradleSourceService> { DefaultGradleSourceService(get(), get(), get(), get(), get()) }
        single<JdkSourceService> { DefaultJdkSourceService(get(), get()) }
        single { BuildManager() }
        single<GradleConnectionService> { DefaultGradleConnectionService() } onClose { it?.close() }
        single { DaemonJvmSelector() }
        single<BuildExecutionService> { DefaultBuildExecutionService(envProvider = get(), initScriptProvider = get(), daemonJvmSelector = get()) }
        single<GradleProvider> {
            DefaultGradleProvider(
                connectionService = get(),
                executionService = get(),
                buildManager = get()
            )
        } onClose { it?.close() }

        single {
            val provider: GradleProvider = get()
            val replManager: ReplManager = get()
            val replEnvironmentService: ReplEnvironmentService = get()
            val envProvider: EnvProvider = get()
            val gradleDocsService: GradleDocsService = get()
            val gradleVersionService: GradleVersionService = get()
            val gradleDependencyService: GradleDependencyService = get()
            val depsDevService: DepsDevService = get()
            val sourcesService: SourcesService = get()
            val gradleSourceService: GradleSourceService = get()
            val indexService: SourceIndexService = get()
            val searchProviders: List<SearchProvider> = getAll()
            val bundledJarProvider: BundledJarProvider = get()
            components(
                provider,
                replManager,
                replEnvironmentService,
                envProvider,
                gradleDocsService,
                gradleVersionService,
                gradleDependencyService,
                depsDevService,
                sourcesService,
                gradleSourceService,
                indexService,
                searchProviders,
                bundledJarProvider
            )
        }

        single {
            val components: List<McpServerComponent> = get()
            val gradleVersionService: GradleVersionService = get()
            val latestGradleVersion = latestGradleVersionSentence(runBlocking { gradleVersionService.resolveLatestStable() })
            createServer(
                get(),
                components,
                latestGradleVersion = latestGradleVersion,
                callBound = { clientCallBound(it, sharedServer) },
                resultNote = resultNote(latestGradleVersion, InstalledSkillsCheck()::note)
            )
        }
    }

    /** [sharedServer] is true when the server runs over HTTP rather than stdio, which changes some clients' limits on a call. */
    fun createKoin(config: ApplicationConfig, sharedServer: Boolean): org.koin.core.KoinApplication = org.koin.dsl.koinApplication {
        allowOverride(false)
        modules(createModule(config, sharedServer))
    }

    fun components(
        provider: GradleProvider,
        replManager: ReplManager,
        replEnvironmentService: ReplEnvironmentService,
        envProvider: EnvProvider,
        gradleDocsService: GradleDocsService,
        gradleVersionService: GradleVersionService,
        gradleDependencyService: GradleDependencyService,
        depsDevService: DepsDevService,
        sourcesService: SourcesService,
        gradleSourceService: GradleSourceService,
        indexService: SourceIndexService,
        searchProviders: List<SearchProvider>,
        bundledJarProvider: BundledJarProvider
    ): List<McpServerComponent> = listOf(
        GradleExecutionTools(provider),
        ReplTools(provider, replManager, replEnvironmentService, envProvider, bundledJarProvider),
        GradleBuildLookupTools(provider.buildManager),
        GradleDocsTools(gradleDocsService, gradleVersionService),
        GradleDependencyTools(gradleDependencyService),
        DependencySearchTools(depsDevService),
        DependencySourceTools(sourcesService, gradleSourceService, indexService, searchProviders),
        SkillTools()
    )

    /**
     * Ends the first result of each MCP session with [latestGradleVersion], for agents whose client doesn't show them the
     * server instructions, such as Antigravity's, followed by [skillsNote]'s note when it has one.
     */
    fun resultNote(
        latestGradleVersion: String,
        skillsNote: (sessionId: String, arguments: JsonObject?) -> String?,
    ): (sessionId: String, arguments: JsonObject?) -> String? {
        val noted = ConcurrentHashMap.newKeySet<String>()
        return { sessionId, arguments ->
            listOfNotNull(latestGradleVersion.takeIf { noted.add(sessionId) }, skillsNote(sessionId, arguments))
                .joinToString("\n")
                .ifEmpty { null }
        }
    }

    /**
     * [latestGradleVersion] ends the instructions' first line, which pi and Codex show alone, cut at 250 characters,
     * so that line has to stay under 250 with the longest version sentence.
     */
    @OptIn(ExperimentalMcpApi::class)
    fun createServer(
        json: Json,
        components: List<McpServerComponent>,
        latestGradleVersion: String = "The latest Gradle version is ${BuildConfig.GRADLE_VERSION}.",
        callBound: (clientName: String?) -> Duration? = { null },
        resultNote: (sessionId: String, arguments: JsonObject?) -> String? = { _, _ -> null },
    ): Server {
        return Server(
            Implementation("gradle-mcp", BuildConfig.APP_VERSION),
            ServerOptions(
                ServerCapabilities(
                    tools = ServerCapabilities.Tools(false),
                    // The skills extension serves a skill's files as resources, so it needs both.
                    resources = ServerCapabilities.Resources(),
                    extensions = mapOf(SKILLS_EXTENSION_ID to EmptyJsonObject)
                ),
                enforceStrictCapabilities = false
            ),
            instructionsProvider = {
                "This server runs Gradle builds and reads their results, dependencies, sources and the Gradle docs. " +
                    "Use it for Gradle work rather than `./gradlew` or the shell. " + latestGradleVersion +
                    "\n\n" +
                    "With its tools, a build's tasks, tests, failures and console can be queried by its Build ID afterwards, " +
                    "a background build can be waited on, and the sources of dependencies, plugins, the JDK and Gradle, which the shell can't reach, can be read and searched. " +
                    "Use `gradle` to run builds and `query_build` or `wait_build` for their progress and results. " +
                    "Use `inspect_dependencies` for the resolved dependency graph and updates, and `read_dependency_sources` and `search_dependency_sources` for dependency, plugin, JDK and Gradle sources. " +
                    "Use `gradle_docs` for official Gradle documentation for the project's Gradle version, instead of a web search."
            }
        ).apply {
            components.forEach { it.register(this, json, callBound, resultNote) }
        }
    }
}
