package dev.rnett.gradle.mcp.tools.dependencies

import dev.rnett.gradle.mcp.maven.DepsDevService
import dev.rnett.gradle.mcp.runCatchingExceptCancellation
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
        @Description("The library as `group:artifact`, such as `org.jetbrains.kotlinx:kotlinx-coroutines-core`, or a plugin by its marker, `<plugin id>:<plugin id>.gradle.plugin`, such as `org.jetbrains.kotlin.jvm:org.jetbrains.kotlin.jvm.gradle.plugin`.")
        val coordinates: String,
        @Description("`offset` is the zero-based first version and `limit` the number of versions (default 5).")
        val pagination: PaginationInput = PaginationInput(limit = 5)
    )

    init {
        tool<LookupMavenVersionsArgs, String>(
        ToolNames.LOOKUP_MAVEN_VERSIONS,
        """
            |Lists the released versions of a Maven library or Gradle plugin, newest first with publish dates, from deps.dev's index of Maven Central, Google's Maven repository and the Gradle Plugin Portal, so a version is checked rather than guessed.
            |A version deps.dev hasn't dated yet, usually a release from the last week or so, is listed first.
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

        // Rethrown so the failure is logged and reported as an error like any other failed call.
        val allVersions = runCatchingExceptCancellation {
            depsDevService.getMavenVersions(group, artifact)
        }.getOrElse { e ->
            throw IllegalStateException(
                "The lookup of $group:$artifact on deps.dev failed: ${e.message ?: e::class.simpleName}. " +
                        "This says nothing about whether the library has releases. " +
                        "Try again shortly, or for a library the project already uses, `${ToolNames.INSPECT_DEPENDENCIES}` with `checkUpdates` asks the project's own repositories.",
                e
            )
        }

        if (allVersions == null) {
            return@tool ToolCallResult(
                "deps.dev has no library $group:$artifact. " +
                        "Maven names are case-sensitive, so check the group and artifact as published. " +
                        "deps.dev covers Maven Central, Google's Maven repository and the Gradle Plugin Portal, so a library published only elsewhere (JitPack, a private repository) isn't found. " +
                        "For a library the project already uses, `${ToolNames.INSPECT_DEPENDENCIES}` with `checkUpdates` asks the project's own repositories."
            )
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
            ) { v -> "- ${v.version} (${v.publishedAt ?: "not dated yet, likely a recent release"})" }
        )
    }
    }
}
