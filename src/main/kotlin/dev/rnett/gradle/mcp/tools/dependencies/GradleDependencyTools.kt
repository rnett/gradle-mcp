package dev.rnett.gradle.mcp.tools.dependencies

import dev.rnett.gradle.mcp.dependencies.DependencyRequestOptions
import dev.rnett.gradle.mcp.dependencies.GradleDependencyService
import dev.rnett.gradle.mcp.dependencies.KeptDependencyReports
import dev.rnett.gradle.mcp.dependencies.normalizeDependencyFilter
import dev.rnett.gradle.mcp.dependencies.model.GradleDependency
import dev.rnett.gradle.mcp.dependencies.model.GradleDependencyReport
import dev.rnett.gradle.mcp.dependencies.model.GradleProjectDependencies
import dev.rnett.gradle.mcp.gradle.BuildId
import dev.rnett.gradle.mcp.gradle.GradleProjectPath
import dev.rnett.gradle.mcp.gradle.build.BoundedWait
import dev.rnett.gradle.mcp.mcp.McpServerComponent
import dev.rnett.gradle.mcp.mcp.ToolCallResult
import dev.rnett.gradle.mcp.mcp.currentCallBound
import dev.rnett.gradle.mcp.tools.GradleProjectRootInput
import dev.rnett.gradle.mcp.tools.MAX_TEXT_PAGE_BYTES
import dev.rnett.gradle.mcp.tools.PaginationInput
import dev.rnett.gradle.mcp.tools.ToolNames
import dev.rnett.gradle.mcp.tools.handedOffMessage
import dev.rnett.gradle.mcp.tools.paginate
import dev.rnett.gradle.mcp.tools.resolve
import dev.rnett.gradle.mcp.tools.utf8Size
import io.github.smiley4.schemakenerator.core.annotations.Description
import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations
import kotlinx.serialization.Serializable
import kotlin.time.Clock
import kotlin.time.Instant

class GradleDependencyTools(
    private val dependencyService: GradleDependencyService
) : McpServerComponent("Project Dependency Tools", "Tools for querying Gradle dependencies and checking for updates.") {

    @Serializable
    data class InspectDependenciesArgs(
        val projectRoot: GradleProjectRootInput = GradleProjectRootInput.DEFAULT,
        @Description("Reports only this Gradle project, such as `:app`, or `:` for the root project. Left out, the report covers every project of the build in one Gradle run; naming one is quicker on a large build.")
        val projectPath: GradleProjectPath? = null,
        @Description("Reports only this configuration, such as `runtimeClasspath`.")
        val configuration: String? = null,
        @Description("Reports only this source set's configurations, such as `test`. `buildscript` reports the project's plugins.")
        val sourceSet: String? = null,
        @Description("Narrows the report and the update check to dependencies matching this regex over the whole of `group:name:version[:variant]`; unresolved dependencies match as `group:name` and project dependencies as `project::path`. Blank is ignored.")
        val dependency: String? = null,
        @Description("Checks the project's repositories, and the build script's for plugins, for newer versions, which needs the network, and marks each dependency that has one with `[UPDATE AVAILABLE: <version>]`. `[UPDATE CHECK SKIPPED]` marks one whose check failed, and Gradle's reasons for failed checks are listed above the dependencies, once per cause.")
        val checkUpdates: Boolean = false,
        @Description("Shows only direct dependencies, and checks only them for updates. Set to false for the full tree.")
        val onlyDirect: Boolean = true,
        @Description("Adds, for each dependency, what depends on it directly. Processes the full graph, overriding `onlyDirect`.")
        val includeConsumers: Boolean = false,
        @Description("Returns only the dependencies that have updates, as `group:artifact: current → latest` with the projects that use each, and those whose check failed, marked `[UPDATE CHECK SKIPPED]`, with Gradle's reasons for them listed above the dependencies. Turns on `checkUpdates`.")
        val updatesOnly: Boolean = false,
        @Description("Ignores pre-release versions, such as alpha, beta and rc, when checking for updates.")
        val stableOnly: Boolean = false,
        @Description("Considers only update versions matching this regex, such as `1\\..*` for versions starting with 1.")
        val versionFilter: String? = null,
        val pagination: PaginationInput = PaginationInput.DEFAULT_ITEMS,
        @Description("Leaves the project's plugins out of the report.")
        val excludeBuildscript: Boolean = false,
        @Description("Runs Gradle even when an earlier report could answer, and has it ask the repositories again, which is slower and needs the network. For a change outside the build's files, such as an environment variable, another file the build reads, an included build outside the project, or a new snapshot in a repository.")
        val fresh: Boolean = false
    )

    private val keptReports = KeptDependencyReports(dependencyService)

    init {
        tool<InspectDependenciesArgs, String>(
        ToolNames.INSPECT_DEPENDENCIES,
        """
            |Shows the project's resolved dependencies, plugins and the versions Gradle actually selected, which reading build files misses. It shows each configuration's direct dependencies unless the full tree is asked for with `onlyDirect` false. It can also check for newer versions and show what depends on each dependency.
            |While the build's files are unchanged, a question an earlier report already holds the answer to is answered from that report, and says so.
            |When the client would end the call before the report's Gradle run finishes, the run carries on in the background and the call returns its Build ID, to wait on with `${ToolNames.WAIT_BUILD}` before asking again.
            |`${ToolNames.LOOKUP_MAVEN_VERSIONS}` lists a library's released versions, and running `dependencyInsight` with `${ToolNames.GRADLE}` explains why a version was selected.
        """.trimMargin(),
        toolAnnotations = ToolAnnotations(readOnlyHint = true)
    ) { it, progressReporter ->
        val root = it.projectRoot.resolve()
        // updatesOnly forces checkUpdates regardless of the explicit checkUpdates value.
        val checkUpdatesEnabled = it.checkUpdates || it.updatesOnly
        val dependencyFilter = normalizeDependencyFilter(it.dependency)
        // includeConsumers implies full-graph processing: force onlyDirect=false so inversion
        // sees the whole resolved graph (mirrors how updatesOnly forces checkUpdates).
        val onlyDirectEnabled = it.onlyDirect && !it.includeConsumers
        val run = with(progressReporter) {
            keptReports.answer(
                projectRoot = root,
                projectPath = it.projectPath?.path,
                options = DependencyRequestOptions(
                    configuration = it.configuration,
                    sourceSet = it.sourceSet,
                    dependency = dependencyFilter,
                    checkUpdates = checkUpdatesEnabled,
                    versionFilter = it.versionFilter,
                    stableOnly = it.stableOnly,
                    onlyDirect = onlyDirectEnabled,
                    includeConsumers = it.includeConsumers,
                    excludeBuildscript = it.excludeBuildscript, // Use the arg value (default false)
                    fresh = it.fresh,
                    skipUnmatchedProjects = true,
                    detectJdk = false
                ),
                question = it.copy(pagination = PaginationInput.DEFAULT_ITEMS, fresh = false),
                isLaterPage = it.pagination.offset > 0,
                handOffAfter = currentCallBound()
            )
        }
        val answer = when (run) {
            is BoundedWait.Finished -> run.value
            is BoundedWait.HandedOff -> return@tool ToolCallResult(handedOffReportMessage(run.buildId))
        }
        val report = answer.keptReportStartedAt?.let { answer.report.copy(notes = listOf(reuseNote(it)) + answer.report.notes) } ?: answer.report

        ToolCallResult(
            if (it.updatesOnly) {
                formatUpdatesSummary(report, it.pagination)
            } else {
                formatDependencyReport(report, it.pagination, checkUpdatesEnabled)
            }
        )
    }
    }

    private fun handedOffReportMessage(id: BuildId): String = handedOffMessage(
        id,
        "The dependency report",
        "ask the same question again, which Gradle's caches usually make quick. " +
            "If that is handed off too, narrow the question with `projectPath`, `configuration`, `sourceSet` or `dependency`."
    )

    private fun reuseNote(reportStartedAt: Instant): String {
        val age = when (val minutes = (Clock.System.now() - reportStartedAt).inWholeMinutes) {
            0L -> "less than a minute"
            1L -> "1 minute"
            else -> "$minutes minutes"
        }
        return "This answer comes from a report Gradle made $age ago, and no build file has changed since. Set `fresh` to run Gradle again."
    }

    internal fun formatDependencyReport(
        report: GradleDependencyReport,
        pagination: PaginationInput,
        checkUpdatesEnabled: Boolean = false
    ): String {
        // Notes (e.g. a filter that found no dependency candidates) are part of the response contract and
        // must surface even when there are no projects to render.
        if (report.projects.isEmpty()) {
            return buildString {
                appendLine("No projects found.")
                report.notes.forEach { appendLine("Note: $it") }
            }.trim()
        }

        return buildString {
            appendLine("Dependency Report")
            appendLine("Note: (*) indicates a dependency that has already been listed; its transitive dependencies are not shown again.")
            report.notes.forEach { appendLine("Note: $it") }
            if (checkUpdatesEnabled) appendUpdateCheckFailures(report)
            appendLine()

            val pagedProjects = paginate(
                report.projects, pagination, "projects",
                maxBytes = MAX_TEXT_PAGE_BYTES - utf8Size(),
                cutHint = " Narrow the report with `configuration`, `sourceSet` or `dependency`."
            ) { project ->
                buildString {
                    formatProject(project, checkUpdatesEnabled)
                }.trim()
            }
            append(pagedProjects)
        }.trim()
    }

    private fun StringBuilder.formatProject(project: GradleProjectDependencies, checkUpdatesEnabled: Boolean = false) {
        appendLine("Project: ${project.path}")
        if (project.repositories.isNotEmpty()) {
            appendLine("  Repositories:")
            project.repositories.forEach { repo ->
                appendLine("    - ${repo.name}${repo.url?.let { " ($it)" } ?: ""}")
            }
        }

        val sortedConfigs = project.configurations.sortedBy { project.configurationDepth(it.name) }
        val includedConfigs = project.configurations.associateBy { it.name }

        sortedConfigs.forEach { config ->
            if (config.isInternal) return@forEach
            appendLine("  Configuration: ${config.name}${config.description?.let { " ($it)" } ?: ""}")
            if (config.extendsFrom.isNotEmpty()) {
                appendLine("    Extends from: ${config.extendsFrom.joinToString(", ")}")
            }

            config.resolutionFailure?.let {
                appendIndentedLines("    Couldn't be resolved: ", it, "      ")
                return@forEach
            }

            val parents = project.transitiveExtendsFrom(config.name)

            val filteredDeps = config.dependencies.filter { dep ->
                val match = parents.any { parentName ->
                    val parent = includedConfigs[parentName]
                    if (parent != null) {
                        val canSkip = parent.isResolvable || !config.isResolvable
                        if (canSkip) {
                            val parentDep = parent.dependencies.find {
                                (it.group == dep.group && it.name == dep.name) || it.id == dep.id
                            }
                            parentDep != null && parentDep.version == dep.version
                        } else false
                    } else false
                }
                !match
            }

            if (filteredDeps.isEmpty() && config.dependencies.isNotEmpty()) {
                appendLine("    (all dependencies inherited from parents)")
            } else if (config.dependencies.isEmpty()) {
                appendLine("    (no dependencies)")
            } else {
                renderDependencies(filteredDeps, 2, checkUpdatesEnabled = checkUpdatesEnabled) { dep ->
                    if (dep.fromConfiguration != null) {
                        val parent = includedConfigs[dep.fromConfiguration]
                        val parentDep = parent?.dependencies?.find {
                            (it.group == dep.group && it.name == dep.name) || it.id == dep.id
                        }
                        // A configuration that only declares dependencies lists them without a version.
                        if (parentDep?.version != null && parentDep.version != dep.version) {
                            " (was ${parentDep.version} in ${dep.fromConfiguration})"
                        } else null
                    } else null
                }
            }
        }
    }

    internal fun formatUpdatesSummary(report: GradleDependencyReport, pagination: PaginationInput): String {
        val updates = report.projects.flatMap { project ->
            val configToSourceSets = project.sourceSets.flatMap { ss -> ss.configurations.map { it to ss.name } }
                .groupBy({ it.first }, { it.second })

            // A single visited set per project deduplicates the same (projectPath, group:artifact)
            // across configurations and across diamond-dependency subtrees, avoiding redundant entries
            // before groupBy. The init script controls whether transitive deps appear in the model.
            val visited = mutableMapOf<String, MutableSet<String>>()
            project.configurations.flatMap { config ->
                val sourceSets = configToSourceSets[config.name] ?: emptyList()
                config.dependencies.flatMap { dep ->
                    findUpdates(dep, project.path, sourceSets.toSet(), visited)
                }
            }
        }

        // Group by dep coordinate (group:artifact) across all projects.
        // Note: when the same group:artifact resolves to different versions across projects,
        // the first project's currentVersion is shown. Use inspect_dependencies with a specific
        // dependency filter to see per-project version details.
        // Keyed by whether the check failed too, so a dependency that can move in one project and wasn't checked in another is listed once for each.
        val groupedUpdates = updates.groupBy { it.dependencyId to (it.latestVersion == null) }
            .mapValues { (_, depUpdates) ->
                depUpdates.groupBy { it.projectPath }
                    .mapValues { (_, projectUpdates) -> projectUpdates.flatMap { it.sourceSets }.toSet().sorted() }
                    .toList().sortedBy { it.first }
            }
            .toList().sortedWith(compareBy({ it.first.first }, { it.first.second }))

        // A configuration that couldn't be resolved contributes nothing above, so each is named on every page instead.
        fun StringBuilder.appendNotChecked() {
            report.projects.forEach { project ->
                project.configurations.filter { !it.isInternal }.forEach { config ->
                    config.resolutionFailure?.let {
                        // Named by its Gradle path, as the configuration-scoped tools take it, such as `:app:buildscript:classpath`.
                        val configurationPath = "${project.path.removeSuffix(":")}:${config.name}"
                        appendIndentedLines("Not checked: $configurationPath couldn't be resolved: ", it, "  ")
                    }
                }
            }
        }

        return buildString {
            appendLine(if (updates.any { it.latestVersion != null }) "Available Dependency Updates:" else "No dependency updates found.")
            report.notes.forEach { appendLine("Note: $it") }
            appendNotChecked()
            appendUpdateCheckFailures(report)
            if (groupedUpdates.isNotEmpty()) {
                val paged = paginate(groupedUpdates, pagination, "dependency updates", maxBytes = MAX_TEXT_PAGE_BYTES - utf8Size()) { (key, projectSourceSets) ->
                    buildString {
                        val (dependencyId, checkFailed) = key
                        // Get current/latest version from the first update for this dependencyId
                        val firstUpdate = updates.first { it.dependencyId == dependencyId && (it.latestVersion == null) == checkFailed }
                        if (checkFailed) {
                            appendLine("- $dependencyId: ${firstUpdate.currentVersion} [UPDATE CHECK SKIPPED]")
                        } else {
                            appendLine("- $dependencyId: ${firstUpdate.currentVersion} → ${firstUpdate.latestVersion}")
                        }
                        appendLine("  Found in:")
                        projectSourceSets.forEach { (projectPath, sourceSets) ->
                            val ssInfo = if (sourceSets.isNotEmpty()) " (${sourceSets.joinToString(", ")})" else ""
                            appendLine("    - $projectPath$ssInfo")
                        }
                    }.trim()
                }
                append(paged)
            }
        }.trim()
    }

    /**
     * Appends Gradle's reasons for the failed update checks of the dependencies the report marks as skipped, once per cause.
     * A failure whose dependency isn't in the report, such as one a filter dropped, isn't shown, unless the report shows Gradle's note that a repository is disabled.
     */
    private fun StringBuilder.appendUpdateCheckFailures(report: GradleDependencyReport) {
        val failedModules = mutableSetOf<String>()
        val reasonsByCause = linkedMapOf<String, String>()
        report.projects.forEach { project ->
            if (project.updateCheckFailures.isEmpty()) return@forEach
            val seenInProject = mutableSetOf<String>()
            project.configurations.filter { !it.isInternal }.forEach { config ->
                config.allDependencies().filter { isUpdateCheckSkipped(it) }.forEach { dep ->
                    val module = "${dep.group}:${dep.name}"
                    if (!seenInProject.add(module)) return@forEach
                    val reason = project.updateCheckFailures[module] ?: return@forEach
                    failedModules.add(module)
                    reasonsByCause.putIfAbsent(updateCheckFailureCause(module, reason), reason)
                }
            }
        }
        if (reasonsByCause.isEmpty()) return
        // Gradle gives a disabled repository's real error only to the first check that reached it, which a filter may have dropped.
        // Which repository a reason came from isn't known, so a shown note brings every other failure's reason with it.
        if (reasonsByCause.values.any { disabledRepositoryNote.containsMatchIn(it) }) {
            report.projects.forEach { project ->
                project.updateCheckFailures.forEach { (module, reason) ->
                    if (!disabledRepositoryNote.containsMatchIn(reason)) reasonsByCause.putIfAbsent(updateCheckFailureCause(module, reason), reason)
                }
            }
        }
        val count = failedModules.size
        appendLine("Update checks failed for $count ${if (count == 1) "dependency" else "dependencies"}. Gradle's reasons:")
        reasonsByCause.values.forEach { appendIndentedLines("  ", it, "  ") }
    }

    /** Gradle's note on a check that didn't go to a repository it disabled earlier in the run, as Gradle 8.8 and later word it and as earlier versions do. */
    private val disabledRepositoryNote = Regex("""Repository .+ is disabled due to earlier error below:|Skipped due to earlier error""")

    /**
     * What makes two failed checks one cause: the reason without the module's own name, as `group:name` and as its path in a Maven repository,
     * so the same repository error for different modules reads alike.
     */
    private fun updateCheckFailureCause(module: String, reason: String): String {
        val group = module.substringBefore(':')
        val name = module.substringAfter(':')
        return reason.replace(module, "").replace("${group.replace('.', '/')}/$name", "")
    }

    /** Appends [text] after [firstPrefix], with each further line of it after [continuationIndent]. */
    private fun StringBuilder.appendIndentedLines(firstPrefix: String, text: String, continuationIndent: String) {
        text.lines().forEachIndexed { i, line ->
            appendLine((if (i == 0) firstPrefix else continuationIndent) + line)
        }
    }

    private data class DependencyUpdate(
        val projectPath: String,
        val dependencyId: String,
        val currentVersion: String,
        /** Null when the update check for this dependency failed. */
        val latestVersion: String?,
        val sourceSets: Set<String>
    )

    /** Key used to track already-rendered nodes in the dependency tree. */
    internal data class DepVisitKey(val id: String, val variant: String?, val capabilities: List<String>)

    /** Returns true when [dep] has a known newer version available. */
    private fun isUpdateAvailable(dep: GradleDependency): Boolean =
        dep.latestVersion != null && dep.version != null && dep.latestVersion != dep.version

    /** Returns true when the report marks [dep] `[UPDATE CHECK SKIPPED]`, with update checks on. */
    private fun isUpdateCheckSkipped(dep: GradleDependency): Boolean =
        !isUpdateAvailable(dep) && !dep.updatesChecked

    private fun findUpdates(
        dep: GradleDependency,
        projectPath: String,
        sourceSets: Set<String>,
        visited: MutableMap<String, MutableSet<String>>
    ): List<DependencyUpdate> = buildList {
        val key = "$projectPath|${dep.group}:${dep.name}"
        val firstVisit = !visited.containsKey(key)
        val seenSourceSets = visited.getOrPut(key) { mutableSetOf() }
        val newlyAdded = seenSourceSets.addAll(sourceSets)

        if (!firstVisit && !newlyAdded) return@buildList

        // A dependency whose check failed is listed too, so it never reads as up to date.
        val updateAvailable = isUpdateAvailable(dep)
        if (dep.version != null && (updateAvailable || !dep.updatesChecked)) {
            add(
                DependencyUpdate(
                    projectPath = projectPath,
                    dependencyId = "${dep.group}:${dep.name}",
                    currentVersion = dep.version,
                    latestVersion = if (updateAvailable) dep.latestVersion else null,
                    sourceSets = sourceSets
                )
            )
        }
        dep.children.forEach { addAll(findUpdates(it, projectPath, sourceSets, visited)) }
    }

    private fun StringBuilder.renderDependencies(
        deps: List<GradleDependency>,
        indent: Int,
        checkUpdatesEnabled: Boolean = false,
        visited: MutableSet<DepVisitKey> = mutableSetOf(),
        noteProvider: (GradleDependency) -> String? = { null }
    ) {
        deps.forEach { dep ->
            val key = DepVisitKey(dep.id, dep.variant, dep.capabilities)
            val alreadyVisited = !visited.add(key)

            append("  ".repeat(indent))
            append("- ${dep.id}")

            noteProvider(dep)?.let { append(it) }

            if (alreadyVisited) {
                append(" (*)")
            }
            // isUpdateAvailable checks dep.version != null, so [UPDATE AVAILABLE] never fires for
            // null-version deps — consistent with the findUpdates path.
            if (isUpdateAvailable(dep)) {
                append(" [UPDATE AVAILABLE: ${dep.latestVersion}]")
            } else if (checkUpdatesEnabled && isUpdateCheckSkipped(dep)) {
                append(" [UPDATE CHECK SKIPPED]")
            }
            // An unresolved dependency's reason is Gradle's failure with its causes, one per line, so the lines after the first go under it.
            val reasonLines = dep.reason?.lines()
            if (reasonLines != null) {
                append(" (${reasonLines.first()})")
            }
            appendLine()
            reasonLines?.drop(1)?.forEach { appendLine("  ".repeat(indent + 2) + it) }
            dep.consumers?.takeIf { it.isNotEmpty() }?.let { consumers ->
                append("  ".repeat(indent + 1))
                appendLine("Consumers:")
                consumers.forEach { consumer ->
                    append("  ".repeat(indent + 2))
                    append("- ${consumer.id}")
                    if (consumer.variant != null) {
                        append(" (variant: ${consumer.variant})")
                    }
                    if (consumer.fromConfiguration != null) {
                        append(" (from: ${consumer.fromConfiguration})")
                    }
                    appendLine()
                }
            }
            if (!alreadyVisited) {
                renderDependencies(dep.children, indent + 1, checkUpdatesEnabled, visited, noteProvider)
            }
        }
    }
}
