package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.GradleVersionService
import dev.rnett.gradle.mcp.LatestStableGradleVersion
import dev.rnett.gradle.mcp.dependencies.gradle.GradleDocsNotFoundException
import dev.rnett.gradle.mcp.dependencies.gradle.docs.DocsPageContent
import dev.rnett.gradle.mcp.dependencies.gradle.docs.GradleDocsPreparingException
import dev.rnett.gradle.mcp.dependencies.gradle.docs.GradleDocsService
import dev.rnett.gradle.mcp.isLatestStableAlias
import dev.rnett.gradle.mcp.mcp.McpServerComponent
import dev.rnett.gradle.mcp.mcp.ToolCallResult
import io.github.smiley4.schemakenerator.core.annotations.Description
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations
import kotlinx.serialization.Serializable
import kotlin.io.path.Path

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
        val chosen = chooseVersion(args.version, args.projectRoot)
        val version = chosen.version
        fun text(body: String) = CallToolResult(listOf(TextContent("${chosen.line}\n\n$body")))
        val result = try {
            with(progressReporter) {
                when {
                    args.path != null -> {
                        when (val content = gradleDocsService.getDocsPageContent(args.path, version)) {
                            is DocsPageContent.Markdown -> text(pageLines(content.content, args.pagination ?: PaginationInput.ALL_LINES).toString())
                            is DocsPageContent.Image -> CallToolResult(listOf(ImageContent(content.base64, content.mimeType)))
                        }
                    }

                    args.query != null -> {
                        val pagination = args.pagination ?: PaginationInput.DEFAULT_ITEMS
                        val response = gradleDocsService.searchDocs(args.query, version, pagination)
                        if (response.error != null) {
                            CallToolResult(listOf(TextContent(response.error)), isError = true)
                        } else if (response.results.isEmpty() && pagination.offset == 0) {
                            text("No documentation matches found for '${args.query}'.")
                        } else {
                            val header = buildString {
                                if (response.interpretedQuery != null) {
                                    appendLine("Interpreted query: `${response.interpretedQuery}`")
                                }
                                appendLine("Search results for '${args.query}':\n")
                            }
                            val pagedResults = paginate(response.results, pagination, "matches", isAlreadyPaged = true, hasMore = response.hasMore) { result ->
                                "### ${result.title}\nSection: `${result.tag}` | Path: `${result.path}`\n\n${result.snippet}\n"
                            }
                            text(header + pagedResults)
                        }
                    }

                    else -> {
                        val summaries = gradleDocsService.summarizeSections(version)
                        if (summaries.isEmpty()) {
                            text("No documentation sections found.")
                        } else {
                            val pagedSummaries = paginate(summaries, args.pagination ?: PaginationInput.DEFAULT_ITEMS, "sections") { section ->
                                "- **${section.displayName}** (`tag:${section.tag}`): ${section.count} pages"
                            }
                            text(
                                "Documentation sections:\n\n$pagedSummaries" +
                                        "\n\nUse `query=\"tag:<tag> ...\"` to search a specific section, or provide a `path` from search results to read a page."
                            )
                        }
                    }
                }
            }
        } catch (e: GradleDocsPreparingException) {
            CallToolResult(listOf(TextContent(stillPreparingMessage(e.version))))
        } catch (e: GradleDocsNotFoundException) {
            CallToolResult(listOf(TextContent(docsNotFoundMessage(e.version, e.url, versionService.resolveLatestStable().version))), isError = true)
        }
        ToolCallResult(result)
    }
    }

    private fun stillPreparingMessage(version: String) =
        "The docs for Gradle $version are still being downloaded and indexed. This carries on in the background, since the client may end a call that runs longer; " +
                "make the same call again shortly to read them."

    /** A concrete Gradle version and the line every text result opens with, naming it and how it was chosen. */
    private data class ChosenVersion(val version: String, val line: String)

    private suspend fun chooseVersion(version: String?, projectRoot: GradleProjectRootInput?): ChosenVersion {
        if (version != null && !isLatestStableAlias(version)) return ChosenVersion(version, "Gradle $version docs.")

        val because = if (version != null) {
            null
        } else {
            val root = try {
                (projectRoot ?: GradleProjectRootInput.DEFAULT).resolve()
            } catch (_: IllegalArgumentException) {
                null
            }
            if (root == null) {
                "because no project was given"
            } else {
                val wrapperVersion = GradlePathUtils.getGradleVersion(Path(root.projectRoot))
                if (wrapperVersion != null) return ChosenVersion(wrapperVersion, "Gradle $wrapperVersion docs (the project's wrapper version).")
                "because the project's wrapper doesn't name a Gradle release"
            }
        }

        val latest = versionService.resolveLatestStable()
        val how = when (latest.source) {
            LatestStableGradleVersion.Source.FETCHED_LIVE -> listOfNotNull("the latest stable release", because).joinToString(", ")
            LatestStableGradleVersion.Source.BUNDLED_FALLBACK -> "this server's own Gradle version, standing in because the latest release couldn't be looked up"
        }
        return ChosenVersion(latest.version, "Gradle ${latest.version} docs ($how).")
    }
}

/** Why Gradle publishes no docs archive named [version], and what to name instead, from Gradle's naming and [latestStable] alone. */
private fun docsNotFoundMessage(version: String, url: String, latestStable: String): String {
    val parts = version.split('.').map { it.toIntOrNull() }.takeIf { null !in it }?.filterNotNull()
    val latestParts = latestStable.split('.').map { it.toIntOrNull() ?: 0 }
    val noSuchRelease = "no Gradle release has that name; the latest release is $latestStable"
    val reason = when {
        parts == null -> noSuchRelease
        compareVersionParts(parts, listOf(6, 1)) < 0 -> "docs archives start at Gradle 6.1, so earlier releases have none"
        compareVersionParts(parts, latestParts) > 0 -> "it's newer than the latest release, $latestStable"
        parts.size == 2 && parts[0] >= 9 -> "Gradle 9 and later name every release with a patch number, so try `${parts[0]}.${parts[1]}.0`"
        parts.size == 3 && parts[0] <= 8 && parts[2] == 0 -> "Gradle 8 and earlier name a minor's first release without a patch number, so try `${parts[0]}.${parts[1]}`"
        else -> noSuchRelease
    }
    return "Gradle publishes no docs for version `$version`: $reason.\nDownload URL: $url"
}

private fun compareVersionParts(a: List<Int>, b: List<Int>): Int {
    for (i in 0 until maxOf(a.size, b.size)) {
        val diff = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
        if (diff != 0) return diff
    }
    return 0
}
