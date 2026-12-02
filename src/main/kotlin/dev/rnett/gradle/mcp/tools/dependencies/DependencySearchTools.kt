package dev.rnett.gradle.mcp.tools.dependencies

import dev.rnett.gradle.mcp.maven.DepsDevService
import dev.rnett.gradle.mcp.mcp.McpServerComponent
import dev.rnett.gradle.mcp.mcp.ToolCallResult
import dev.rnett.gradle.mcp.tools.PaginationInput
import dev.rnett.gradle.mcp.tools.ToolNames
import dev.rnett.gradle.mcp.tools.paginate
import io.github.smiley4.schemakenerator.core.annotations.Description
import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations
import kotlinx.serialization.Serializable

class DependencySearchTools(
    private val depsDevService: DepsDevService
) : McpServerComponent("Dependency Search Tools", "Tools for querying maven repositories for dependency information.") {

    @Serializable
    data class LookupMavenVersionsArgs(
        @Description("The library as `group:artifact`, such as `org.jetbrains.kotlinx:kotlinx-coroutines-core`.")
        val coordinates: String,
        @Description("`offset` is the zero-based first version and `limit` the number of versions (default 5).")
        val pagination: PaginationInput = PaginationInput(limit = 5)
    )

    init {
        tool<LookupMavenVersionsArgs, String>(
        ToolNames.LOOKUP_MAVEN_VERSIONS,
        """
            |Lists the released versions of a Maven library, newest first with publish dates, from deps.dev's index of Maven Central, so a version is checked rather than guessed.
            |`${ToolNames.INSPECT_DEPENDENCIES}` shows whether and at which version the project already uses it.
        """.trimMargin(),
        toolAnnotations = ToolAnnotations(readOnlyHint = true)
    ) { args, _ ->
        val parts = args.coordinates.split(":")
        if (parts.size < 2) {
            return@tool ToolCallResult(
                "coordinates must be in 'group:artifact' format (e.g. 'org.jetbrains.kotlinx:kotlinx-serialization-json')",
                isError = true
            )
        }
        val group = parts[0]
        val artifact = parts[1]

        val allVersions = try {
            depsDevService.getMavenVersions(group, artifact)
        } catch (e: Exception) {
            emptyList()
        }

        if (allVersions.isEmpty()) {
            return@tool ToolCallResult("No versions found for $group:$artifact")
        }

        ToolCallResult(
            "Versions for $group:$artifact:\n" + paginate(
                items = allVersions,
                pagination = args.pagination,
                itemName = "versions",
                total = allVersions.size
            ) { v -> "- ${v.version} (${v.publishedAt})" }
        )
    }
    }
}
