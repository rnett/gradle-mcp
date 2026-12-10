package dev.rnett.gradle.mcp.tools.dependencies

import dev.rnett.gradle.mcp.dependencies.GradleSourceService
import dev.rnett.gradle.mcp.dependencies.SourcesService
import dev.rnett.gradle.mcp.dependencies.normalizeDependencyFilter
import dev.rnett.gradle.mcp.dependencies.model.MergedSourcesDir
import dev.rnett.gradle.mcp.dependencies.model.SessionViewSourcesDir
import dev.rnett.gradle.mcp.dependencies.model.SourcesDir
import dev.rnett.gradle.mcp.dependencies.search.DeclarationSearch
import dev.rnett.gradle.mcp.dependencies.search.FullTextSearch
import dev.rnett.gradle.mcp.dependencies.search.GlobSearch
import dev.rnett.gradle.mcp.dependencies.search.NestedPackageContents
import dev.rnett.gradle.mcp.dependencies.search.PackageContents
import dev.rnett.gradle.mcp.dependencies.search.SearchProvider
import dev.rnett.gradle.mcp.dependencies.search.SearchResponse
import dev.rnett.gradle.mcp.dependencies.search.SearchResult
import dev.rnett.gradle.mcp.dependencies.search.SearchResult.Companion.DEFAULT_SNIPPET_RANGE
import dev.rnett.gradle.mcp.mcp.McpServerComponent
import dev.rnett.gradle.mcp.mcp.ToolCallResult
import dev.rnett.gradle.mcp.tools.GradleProjectRootInput
import dev.rnett.gradle.mcp.tools.PaginationInput
import dev.rnett.gradle.mcp.tools.ToolNames
import dev.rnett.gradle.mcp.tools.pageLines
import dev.rnett.gradle.mcp.tools.paginate
import dev.rnett.gradle.mcp.tools.paginateText
import dev.rnett.gradle.mcp.tools.resolve
import io.github.smiley4.schemakenerator.core.annotations.Description
import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations
import kotlinx.serialization.Serializable
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.reflect.KClass
import kotlin.time.Clock
import kotlin.time.Instant

class DependencySourceTools(
    private val sourcesService: SourcesService,
    private val gradleSourceService: GradleSourceService,
    private val indexService: dev.rnett.gradle.mcp.dependencies.SourceIndexService,
    private val searchProviders: List<SearchProvider>
) : McpServerComponent("Project Dependency Source Tools", "Tools for searching and inspecting source code of Gradle dependencies.") {
    @Serializable
    enum class SearchType(val providerClass: KClass<out SearchProvider>) {
        DECLARATION(DeclarationSearch::class),
        FULL_TEXT(FullTextSearch::class),
        GLOB(GlobSearch::class)
    }

    @Serializable
    data class ReadDependencySourcesArgs(
        val projectRoot: GradleProjectRootInput = GradleProjectRootInput.DEFAULT,
        @Description("Scopes the call to a Gradle project's dependencies, such as `:app`.")
        val projectPath: String? = null,
        @Description("Scopes the call to one configuration's dependencies, such as `:app:debugCompileClasspath`.")
        val configurationPath: String? = null,
        @Description("Scopes the call to one source set's dependencies, such as `:app:main`. A project's plugins are under its `:buildscript` source set, such as `:buildscript` or `:app:buildscript`.")
        val sourceSetPath: String? = null,
        @Description("Narrows the scope to dependencies whose whole `group:name:version[:variant]` matches this regex (`group:name` for unresolved ones). `jdk` selects only the JDK's sources. Blank is ignored.")
        val dependency: String? = null,
        @Description("Scopes the call to Gradle's own source instead of the project's dependencies.")
        val gradleOwnSource: Boolean = false,
        @Description("What to read: a file or directory as `group/artifact/...` with no version, such as `org.jetbrains.kotlin/kotlin-stdlib/kotlin/collections/List.kt`, with the JDK's files under `jdk/sources/`; or a dotted package name, such as `kotlin.collections`, to list its sub-packages and symbols. Left out, lists the top of the sources root.")
        val path: String? = null,
        @Description("Downloads and indexes the scope's sources again. Only for corrupt or missing files; after a dependency change, use `fresh`.")
        val forceDownload: Boolean = false,
        @Description("Asks Gradle for the scope's dependencies again instead of using the last answer. Use after the project's dependencies change.")
        val fresh: Boolean = false,
        @Description("Which lines to show: `offset` is the zero-based first line and `limit` the number of lines, and a range needs both, since `offset` alone gives 20 lines. Left out, a file is read whole, in pages of whole lines that stop before 10 KB with the next offset in the output, and a directory or package listing shows 100 lines.")
        val pagination: PaginationInput? = null
    )

    init {
        tool<ReadDependencySourcesArgs, String>(
        ToolNames.READ_DEPENDENCY_SOURCES,
        """
            |Reads the source of the project's dependencies and plugins, the JDK and Gradle itself, which the shell can't reach.
            |Every call needs one scope: `projectPath`, `configurationPath`, `sourceSetPath` or `gradleOwnSource`; given several, the last in that list is used.
            |Plugins appear only under a `:buildscript` source set, and the JDK's sources under `jdk/sources/`.
            |The output starts with the absolute path of the sources root. Use `${ToolNames.SEARCH_DEPENDENCY_SOURCES}` to find what to read.
        """.trimMargin(),
        toolAnnotations = ToolAnnotations(readOnlyHint = true)
    ) { args, progressReporter ->
        val root = args.projectRoot.resolve()
        val dependencyFilter = normalizeDependencyFilter(args.dependency)
        val sources = with(progressReporter) {
            resolveSources(
                root,
                args.gradleOwnSource,
                args.sourceSetPath,
                args.configurationPath,
                args.projectPath,
                dependencyFilter,
                args.forceDownload,
                args.fresh,
                null
            )
        }

        val baseDir = sources.sources.normalize()
        val sourcesHeader = formatSourcesHeader(sources, dependencyFilter)
        val listingPagination = args.pagination ?: PaginationInput.DEFAULT_LINES

        if (args.path != null) {
            val targetPath = baseDir.resolve(args.path).normalize()

            if (!targetPath.startsWith(baseDir)) {
                return@tool ToolCallResult("$sourcesHeader\n\nInvalid path: ${args.path}")
            }

            if (!targetPath.exists()) {
                val declarationProvider = searchProviders.filterIsInstance<DeclarationSearch>().firstOrNull()
                if (declarationProvider != null) {
                    with(progressReporter) {
                        if (args.gradleOwnSource) {
                            gradleSourceService.ensureIndexed(sources as MergedSourcesDir, declarationProvider)
                        } else {
                            sourcesService.ensureProviderIndexed(sources, declarationProvider)
                        }
                    }
                }
                val packageContents = try {
                    indexService.listPackageContents(sources, args.path)
                } catch (e: Exception) {
                    return@tool ToolCallResult("$sourcesHeader\n\nPath not found: ${args.path} (Error exploring package: ${e.message})")
                }

                if (packageContents != null) {
                    val nested = indexService.listNestedPackageContents(sources, args.path)
                    val formatted = if (nested != null) formatNestedPackageContents(nested) else formatPackageContents(packageContents)
                    return@tool ToolCallResult("$sourcesHeader\n\nPackage: ${args.path}\n\n" + paginateText(formatted, listingPagination))
                }
                return@tool ToolCallResult("$sourcesHeader\n\nPath not found: ${args.path}")
            }

            if (targetPath.isRegularFile()) {
                val page = pageLines(targetPath.readText(), args.pagination ?: PaginationInput.ALL_LINES, cutHint = " The whole file is under the sources root above.")
                return@tool ToolCallResult("$sourcesHeader\n\nFile: ${args.path}\n```\n${page.window}\n```${page.footer}")
            } else if (targetPath.isDirectory()) {
                return@tool ToolCallResult("$sourcesHeader\n\n" + paginateText(walkDirectory(targetPath, 2), listingPagination))
            } else {
                return@tool ToolCallResult("$sourcesHeader\n\nPath is neither a file nor a directory: ${args.path}")
            }
        } else {
            ToolCallResult("$sourcesHeader\n\n" + paginateText(walkDirectory(baseDir, 2), listingPagination))
        }

    }
    }

    @Serializable
    data class SearchDependencySourcesArgs(
        val projectRoot: GradleProjectRootInput = GradleProjectRootInput.DEFAULT,
        @Description("Scopes the call to a Gradle project's dependencies, such as `:app`.")
        val projectPath: String? = null,
        @Description("Scopes the call to one configuration's dependencies, such as `:app:debugCompileClasspath`.")
        val configurationPath: String? = null,
        @Description("Scopes the call to one source set's dependencies, such as `:app:main`. A project's plugins are under its `:buildscript` source set, such as `:buildscript` or `:app:buildscript`.")
        val sourceSetPath: String? = null,
        @Description("Narrows the scope to dependencies whose whole `group:name:version[:variant]` matches this regex (`group:name` for unresolved ones). `jdk` selects only the JDK's sources. Blank is ignored.")
        val dependency: String? = null,
        @Description("Scopes the call to Gradle's own source instead of the project's dependencies.")
        val gradleOwnSource: Boolean = false,
        @Description(
            "What to search for, in the syntax of `searchType`. " +
                    "FULL_TEXT: a Lucene query, case-insensitive; escape Lucene's special characters, such as `:`, `=` and `+`, with `\\`. " +
                    "DECLARATION: case-sensitive. A bare name matches simple and fully qualified names; `name:Foo` matches simple names only; " +
                    "`fqn:com.example.Foo` matches fully qualified names literally, dots and case included. Both fields take `*` and `?` wildcards, " +
                    "as in `fqn:*.Foo` or `fqn:com.example.*`, and `/regex/` matches fully qualified names by regex. " +
                    "GLOB: a glob over file paths, such as `**/AndroidManifest.xml`, which ignores case only on Windows; " +
                    "a query with none of `*?[]{}\\` is a case-insensitive substring of the path."
        )
        val query: String,
        @Description("FULL_TEXT (default) searches file contents, DECLARATION searches the names of classes, functions and other declarations, and GLOB searches file paths. Each mode's syntax is under `query`.")
        val searchType: SearchType = SearchType.FULL_TEXT,
        @Description("Downloads and indexes the scope's sources again. Only for corrupt or missing files; after a dependency change, use `fresh`.")
        val forceDownload: Boolean = false,
        @Description("Asks Gradle for the scope's dependencies again instead of using the last answer. Use after the project's dependencies change.")
        val fresh: Boolean = false,
        val pagination: PaginationInput = PaginationInput.DEFAULT_ITEMS
    )

    init {
        tool<SearchDependencySourcesArgs, String>(
        ToolNames.SEARCH_DEPENDENCY_SOURCES,
        """
            |Searches the source of the project's dependencies and plugins, the JDK and Gradle itself, which the shell can't reach.
            |Every call needs one scope: `projectPath`, `configurationPath`, `sourceSetPath` or `gradleOwnSource`; given several, the last in that list is used.
            |Plugins appear only under a `:buildscript` source set, and the JDK's sources under `jdk/sources/`.
            |There are three modes: full-text search of file contents (the default), declaration search by name, and glob search of file paths.
            |Matches within $DEFAULT_SNIPPET_RANGE lines of each other in a file come back as one result.
            |Read what it finds with `${ToolNames.READ_DEPENDENCY_SOURCES}`.
        """.trimMargin(),
        toolAnnotations = ToolAnnotations(readOnlyHint = true)
    ) { args, progressReporter ->
        val providerClass = args.searchType.providerClass
        val provider = searchProviders.find { providerClass.isInstance(it) }
            ?: error("Search provider '${args.searchType}' (${providerClass.simpleName}) not registered. This usually indicates a dependency injection configuration error.")

        val root = args.projectRoot.resolve()
        val dependencyFilter = normalizeDependencyFilter(args.dependency)
        val sources = with(progressReporter) {
            resolveSources(
                root,
                args.gradleOwnSource,
                args.sourceSetPath,
                args.configurationPath,
                args.projectPath,
                dependencyFilter,
                args.forceDownload,
                args.fresh,
                provider
            )
        }

        val response = indexService.search(sources, provider, args.query, args.pagination)
        val sourcesHeader = formatSourcesHeader(sources, dependencyFilter)
        if (response.error != null) {
            return@tool ToolCallResult("$sourcesHeader\n\n${response.error}", isError = true)
        }

        ToolCallResult("$sourcesHeader\n\n${formatSearchResults(response, args.query, args.pagination)}")
    }
    }

    private fun formatSearchResults(response: SearchResponse<SearchResult>, query: String, pagination: PaginationInput): String {
        val results = response.results
        if (results.isEmpty() && pagination.offset == 0) {
            return "No results found for '$query'."
        }

        return buildString {
            if (response.interpretedQuery != null) {
                appendLine("Interpreted query: `${response.interpretedQuery}`")
            }
            appendLine("Search results for '$query':\n")
            val paged = paginate(results, pagination, "search results", isAlreadyPaged = true, hasMore = response.hasMore) { result ->
                buildString {
                    val scoreStr = if (result.score != null) " (score: ${"%.2f".format(java.util.Locale.US, result.score)})" else ""
                    appendLine("### File: ${result.relativePath}:${result.line}$scoreStr")
                    appendLine("```")
                    appendLine(result.snippet.trim())
                    appendLine("```")
                }
            }
            append(paged)
        }.trim()
    }

    private fun formatPackageContents(contents: PackageContents): String {
        return buildString {
            if (contents.subPackages.isNotEmpty()) {
                appendLine("Sub-packages:")
                contents.subPackages.forEach { appendLine("- $it/") }
                appendLine()
            }
            if (contents.symbols.isNotEmpty()) {
                appendLine("Symbols:")
                contents.symbols.forEach { appendLine("- $it") }
            }
        }.trim()
    }

    private fun formatNestedPackageContents(contents: NestedPackageContents): String {
        return buildString {
            if (contents.tooManySubPackages) {
                appendLine("Sub-packages (too many sub-packages to expand; use a more specific path):")
                contents.subPackages.forEach { appendLine("- ${it.name}/") }
            } else if (contents.subPackages.isNotEmpty()) {
                appendLine("Sub-packages:")
                for (sub in contents.subPackages) {
                    if (sub.symbols.isEmpty() && sub.subPackages.isEmpty()) {
                        appendLine("- ${sub.name}/")
                    } else if (sub.symbols.isEmpty()) {
                        appendLine("- ${sub.name}/  (${sub.subPackages.size} sub-packages)")
                    } else {
                        appendLine("- ${sub.name}/  (${sub.symbols.size} symbols)")
                    }
                    sub.symbols.forEach { appendLine("    - $it") }
                }
            }
            if (contents.symbols.isNotEmpty()) {
                if (contents.subPackages.isNotEmpty()) appendLine()
                appendLine("Symbols:")
                contents.symbols.forEach { appendLine("- $it") }
            }
        }.trim()
    }

    private fun walkDirectory(dir: Path, maxDepth: Int = 2): String {
        return buildString {
            appendLine(dir.name + "/")
            walkDirectoryImpl(dir, dir, "", 0, maxDepth)
        }
    }

    private fun formatSourcesHeader(sources: SourcesDir, dependency: String? = null): String =
        "Sources root: ${sources.sources.normalize()}\n" +
                "**NOTE:** Dependency directories are junctions/symlinks; use `--follow` or equivalent with tools like `rg` or `fd`.\n" +
                formatRefreshMessage(sources.lastRefresh()) +
                emptyFilteredScopeNote(sources, dependency)

    private fun emptyFilteredScopeNote(sources: SourcesDir, dependency: String?): String {
        val hasEmptyFilteredSession = dependency != null &&
                sources is SessionViewSourcesDir &&
                sources.manifest.dependencies.isEmpty() &&
                sources.manifest.failedDependencies.isEmpty()
        return if (hasEmptyFilteredSession) {
            "\n\n**NOTE:** The selected scope contains no dependency sources, so the dependency filter was not matched against any candidates."
        } else {
            ""
        }
    }

    private fun formatRefreshMessage(lastRefresh: Instant?): String {
        if (lastRefresh == null) return "Sources have not been refreshed yet."
        val now = Clock.System.now()
        val duration = now - lastRefresh
        val timestamp = lastRefresh.toString().substringBefore('.').replace('T', ' ') + " UTC"

        val ago = when {
            duration.inWholeDays > 0 -> "${duration.inWholeDays} ${if (duration.inWholeDays == 1L) "day" else "days"} ago"
            duration.inWholeHours > 0 -> "${duration.inWholeHours} ${if (duration.inWholeHours == 1L) "hour" else "hours"} ago"
            duration.inWholeMinutes > 0 -> "${duration.inWholeMinutes} ${if (duration.inWholeMinutes == 1L) "minute" else "minutes"} ago"
            else -> "just now"
        }

        return "Sources last refreshed at $timestamp ($ago)"
    }

    private fun StringBuilder.walkDirectoryImpl(root: Path, current: Path, prefix: String, depth: Int, maxDepth: Int) {
        if (depth >= maxDepth) return
        val children = current.listDirectoryEntries().sortedBy { it.name }
        for ((index, child) in children.withIndex()) {
            val isLast = index == children.lastIndex
            val marker = if (isLast) "└── " else "├── "
            val atDepthLimit = child.isDirectory() && depth + 1 >= maxDepth
            val countSuffix = if (atDepthLimit) "  (${child.listDirectoryEntries().size} items)" else ""
            appendLine(prefix + marker + child.name + if (child.isDirectory()) "/$countSuffix" else "")
            if (child.isDirectory() && !atDepthLimit) {
                val childPrefix = prefix + if (isLast) "    " else "│   "
                walkDirectoryImpl(root, child, childPrefix, depth + 1, maxDepth)
            }
        }
    }

    context(progress: dev.rnett.gradle.mcp.ProgressReporter)
    private suspend fun resolveSources(
        root: dev.rnett.gradle.mcp.gradle.GradleProjectRoot,
        gradleOwnSource: Boolean,
        sourceSetPath: String?,
        configurationPath: String?,
        projectPath: String?,
        dependency: String?,
        forceDownload: Boolean,
        fresh: Boolean,
        providerToIndex: SearchProvider? = null
    ): SourcesDir {
        return when {
            gradleOwnSource -> gradleSourceService.getGradleSources(root, forceDownload = forceDownload, fresh = fresh, providerToIndex = providerToIndex)
            sourceSetPath != null -> sourcesService.resolveAndProcessSourceSetSources(root, sourceSetPath, dependency = dependency, forceDownload = forceDownload, fresh = fresh, providerToIndex = providerToIndex)
            configurationPath != null -> sourcesService.resolveAndProcessConfigurationSources(root, configurationPath, dependency = dependency, forceDownload = forceDownload, fresh = fresh, providerToIndex = providerToIndex)
            projectPath != null -> sourcesService.resolveAndProcessProjectSources(root, projectPath, dependency = dependency, forceDownload = forceDownload, fresh = fresh, providerToIndex = providerToIndex)
            dependency != null -> throw IllegalArgumentException("Must specify a scope (projectPath, configurationPath, or sourceSetPath) when filtering by dependency.")
            else -> throw IllegalArgumentException("Must specify a scope: projectPath, configurationPath, sourceSetPath, or set gradleOwnSource=true.")
        }
    }
}
