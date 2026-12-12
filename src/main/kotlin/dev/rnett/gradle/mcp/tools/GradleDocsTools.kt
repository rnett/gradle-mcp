package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.GradleVersionService
import dev.rnett.gradle.mcp.dependencies.gradle.docs.DocsPageContent
import dev.rnett.gradle.mcp.dependencies.gradle.docs.GradleDocsPreparingException
import dev.rnett.gradle.mcp.dependencies.gradle.docs.GradleDocsService
import dev.rnett.gradle.mcp.mcp.McpServerComponent
import dev.rnett.gradle.mcp.mcp.ToolCallResult
import io.github.smiley4.schemakenerator.core.annotations.Description
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations
import kotlinx.serialization.Serializable

class GradleDocsTools(
    private val gradleDocsService: GradleDocsService,
    private val versionService: GradleVersionService,
) : McpServerComponent("Gradle Docs Tools", "Tools for querying and reading Gradle documentation.") {

    @Serializable
    data class QueryGradleDocsArgs(
        @Description(
            "Search terms. `tag:<tag> <term>` searches one section: `userguide` (concepts), `dsl` (build script properties and methods), " +
                    "`release-notes`, `best-practices`, `upgrading` (migration between versions), `javadoc` (API) or `samples`."
        )
        val query: String? = null,
        @Description("A page to read, as a path from search results, such as `userguide/command_line_interface.md`; end it with `#fragment` to read one section. `.` lists the page tree. Used over `query`.")
        val path: String? = null,
        @Description("The Gradle version whose docs to use. Left out, the wrapper version is read from `projectRoot` or `GRADLE_MCP_PROJECT_ROOT`, and otherwise the latest stable release is used.")
        val version: String? = null,
        @Description("The project whose wrapper version picks the docs when `version` is left out. Defaults to `GRADLE_MCP_PROJECT_ROOT`.")
        val projectRoot: GradleProjectRootInput? = null,
        @Description("Which lines of a page, or which search results, to show: `offset` is the zero-based first one and `limit` the count, and a range needs both, since `offset` alone gives 20. Left out, a page is read whole, in pages of whole lines that stop before 10 KB with the next offset in the output, and a search shows 20 results.")
        val pagination: PaginationInput? = null
    )

    init {
        tool<QueryGradleDocsArgs, CallToolResult>(
        ToolNames.GRADLE_DOCS,
        """
            |Searches and reads the official Gradle documentation (user guide, DSL reference, release notes, best practices, upgrade guides, javadoc and samples) for the project's own Gradle version, instead of a web search that finds other versions' docs.
            |With no arguments it lists the sections and their tags. Search with `query`, then read a result's `path`.
        """.trimMargin(),
        toolAnnotations = ToolAnnotations(readOnlyHint = true)
    ) { args, progressReporter ->
        val inputVersion = resolveVersion(args.version, args.projectRoot)
        val resolvedVersion = versionService.resolveVersion(inputVersion)
        val result = try {
            with(progressReporter) {
                when {
                    args.path != null -> {
                        val content = gradleDocsService.getDocsPageContent(args.path, resolvedVersion)
                        when (content) {
                            is DocsPageContent.Markdown -> CallToolResult(listOf(TextContent(pageLines(content.content, args.pagination ?: PaginationInput.ALL_LINES).toString())))
                            is DocsPageContent.Image -> CallToolResult(listOf(ImageContent(content.base64, content.mimeType)))
                        }
                    }

                    args.query != null -> {
                        val response = gradleDocsService.searchDocs(args.query, resolvedVersion)
                        if (response.error != null) {
                            CallToolResult(listOf(TextContent(response.error)), isError = true)
                        } else if (response.results.isEmpty()) {
                            CallToolResult(listOf(TextContent("No documentation matches found for '${args.query}' in Gradle $resolvedVersion.")))
                        } else {
                            val header = buildString {
                                if (response.interpretedQuery != null) {
                                    appendLine("Interpreted query: `${response.interpretedQuery}`")
                                }
                                appendLine("Search results for '${args.query}' in Gradle $resolvedVersion:\n")
                            }
                            val pagedResults = paginate(response.results, args.pagination ?: PaginationInput.DEFAULT_ITEMS, "matches") { result ->
                                "### ${result.title}\nSection: `${result.tag}` | Path: `${result.path}`\n\n${result.snippet}\n"
                            }
                            CallToolResult(listOf(TextContent(header + pagedResults)))
                        }
                    }

                    else -> {
                        val summaries = gradleDocsService.summarizeSections(resolvedVersion)
                        if (summaries.isEmpty()) {
                            CallToolResult(listOf(TextContent("No documentation sections found for Gradle $resolvedVersion.")))
                        } else {
                            val pagedSummaries = paginate(summaries, args.pagination ?: PaginationInput.DEFAULT_ITEMS, "sections") { section ->
                                "- **${section.displayName}** (`tag:${section.tag}`): ${section.count} pages"
                            }
                            val text = "Documentation sections for Gradle $resolvedVersion:\n\n$pagedSummaries" +
                                    "\n\nUse `query=\"tag:<tag> ...\"` to search a specific section, or provide a `path` from search results to read a page."
                            CallToolResult(listOf(TextContent(text)))
                        }
                    }
                }
            }
        } catch (e: GradleDocsPreparingException) {
            CallToolResult(listOf(TextContent(stillPreparingMessage(e.version))))
        }
        ToolCallResult(result)
    }
    }

    private fun stillPreparingMessage(version: String) =
        "The docs for Gradle $version are still being downloaded and indexed. This carries on in the background, since the client may end a call that runs longer; " +
                "make the same call again shortly to read them."

    private fun resolveVersion(version: String?, projectRoot: GradleProjectRootInput?): String? {
        if (version != null) return version

        val root = try {
            (projectRoot ?: GradleProjectRootInput.DEFAULT).resolve()
        } catch (_: IllegalArgumentException) {
            null
        }

        if (root != null) {
            val detected = GradlePathUtils.getGradleVersion(kotlin.io.path.Path(root.projectRoot))
            if (detected != null) return detected
        }

        return null
    }
}
