package dev.rnett.gradle.mcp.dependencies

import dev.rnett.gradle.mcp.dependencies.DefaultGradleDependencyService.Companion.BUILDSCRIPT_SOURCE_SET
import dev.rnett.gradle.mcp.dependencies.model.GradleConfigurationDependencies
import dev.rnett.gradle.mcp.dependencies.model.GradleDependency
import dev.rnett.gradle.mcp.dependencies.model.GradleDependencyReport
import dev.rnett.gradle.mcp.dependencies.model.GradleProjectDependencies
import java.util.Collections
import java.util.IdentityHashMap

private const val BUILDSCRIPT_PREFIX = "buildscript:"

/**
 * A dependency report as the init script printed it, parsed but not yet narrowed by the server.
 *
 * @property sourceSetConfigurations each project's configurations by the source set name the init script printed: a Java source set's own name,
 * a Kotlin one's after `kotlin:`, kept apart because the init script picks the Java source set of a name over the Kotlin one where [report] merges them.
 */
class PrintedDependencyReport(
    val report: GradleDependencyReport,
    val sourceSetConfigurations: Map<String, Map<String, List<String>>>
)

/**
 * The server's own narrowing of a parsed report to [options]: the configuration and source set asked for, internal configurations left out
 * unless asked for, the dependency and version filters as one predicate, then consumers.
 */
internal fun narrowDependencyReport(parsed: GradleDependencyReport, options: DependencyRequestOptions): GradleDependencyReport {
    val dependencyFilterRegex = normalizeDependencyFilter(options.dependency)?.let(::Regex)
    val versionFilterRegex = options.versionFilter?.let(::Regex)
    val matcher = if (dependencyFilterRegex != null || versionFilterRegex != null) {
        DependencyFilterMatcher(dependencyFilterRegex, versionFilterRegex, options.checkUpdates)
    } else {
        null
    }

    // If client requested configuration or sourceSet filtering, or internal configuration filtering, apply here
    val filtered = if (!options.configuration.isNullOrBlank() || !options.sourceSet.isNullOrBlank() || !options.includeInternal) {
        val result = parsed.copy(
            projects = parsed.projects.mapNotNull { p ->
                var newConfigs = if (!options.configuration.isNullOrBlank()) p.configurations.filter { it.name == options.configuration } else p.configurations
                if (!options.includeInternal) {
                    newConfigs = newConfigs.filter { !it.isInternal }
                }

                var newSourceSets = if (!options.sourceSet.isNullOrBlank()) {
                    val sourceSetFilter = if (options.sourceSet == BUILDSCRIPT_SOURCE_SET) "buildscript" else options.sourceSet
                    p.sourceSets.filter { it.name == sourceSetFilter || it.name == "kotlin:$sourceSetFilter" }
                } else p.sourceSets

                if (!options.includeInternal) {
                    val validConfigNames = newConfigs.map { it.name }.toSet()
                    newSourceSets = newSourceSets.map { ss ->
                        ss.copy(configurations = ss.configurations.filter { it in validConfigNames })
                    }.filter { it.configurations.isNotEmpty() }
                }

                if (newConfigs.isEmpty() && newSourceSets.isEmpty() && (p.configurations.isNotEmpty() || p.sourceSets.isNotEmpty())) {
                    null
                } else {
                    p.copy(
                        sourceSets = newSourceSets,
                        configurations = newConfigs
                    )
                }
            }
        )
        if (result.projects.isEmpty() && parsed.projects.isNotEmpty()) {
            val msg = listOfNotNull(
                options.configuration?.let { "Configuration '$it'" },
                options.sourceSet?.let { "SourceSet '$it'" }
            ).joinToString(" and ")
            throw IllegalArgumentException("$msg not found in project")
        }
        result
    } else parsed

    val report = filterDependencyTree(filtered, matcher)

    // Opt-in reverse consumer edges. Computed once per invocation on the final report graph
    // (full graph when the caller requested includeConsumers, since the tool forces
    // onlyDirect=false in that case) and memoized across all nodes in the response.
    return if (options.includeConsumers) report.withConsumers() else report
}

/**
 * What the init script would have printed for [options] on [projectPath] (every project when null), cut from this report, which it printed for
 * [printedFor] on [printedForProject] and which covers the question. Null when only a Gradle run can answer: the init script would fail the run,
 * or this report can't tell whether it would, so its message comes from Gradle.
 */
internal fun PrintedDependencyReport.narrowedTo(
    printedForProject: String?,
    printedFor: DependencyRequestOptions,
    projectPath: String?,
    options: DependencyRequestOptions
): GradleDependencyReport? {
    val acrossTheBuild = projectPath == null
    val candidates = if (acrossTheBuild) {
        report.projects
    } else {
        // A project a report across the build left out: only Gradle gives its message.
        listOf(report.projects.find { it.path == projectPath } ?: return null)
    }
    // The server sends `buildscript` as the init script's own name for the plugins' source set, and the init script trims what it gets.
    val sourceSet = options.sourceSet?.let { if (it == "buildscript") BUILDSCRIPT_SOURCE_SET else it }?.trim(' ', '"', '\'')
    val dependencyFilter = normalizeDependencyFilter(options.dependency)?.let(::Regex)
    val cutToDirect = options.onlyDirect && !printedFor.onlyDirect
    val withoutUpdateData = printedFor.checkUpdates && !options.checkUpdates

    val projects = candidates.mapNotNull { project ->
        val printed = project.narrowedTo(
            sourceSetConfigurations[project.path].orEmpty(), printedFor, options.configuration, sourceSet, options.excludeBuildscript, dependencyFilter,
            cutToDirect, withoutUpdateData
        )
        when (printed) {
            is ProjectNarrowing.Printed -> printed.project
            // The init script leaves such a project out of a run across the build, and fails a run for it alone with a message only it writes.
            ProjectNarrowing.LeftOut -> if (acrossTheBuild) null else return null
            ProjectNarrowing.Unknown -> return null
        }
    }
    // Every project left out fails the run, with the init script's messages.
    if (projects.isEmpty() && candidates.isNotEmpty()) return null
    return report.copy(projects = projects)
}

private sealed interface ProjectNarrowing {
    class Printed(val project: GradleProjectDependencies) : ProjectNarrowing
    data object LeftOut : ProjectNarrowing
    data object Unknown : ProjectNarrowing
}

private fun GradleProjectDependencies.narrowedTo(
    printedSourceSets: Map<String, List<String>>,
    printedFor: DependencyRequestOptions,
    configuration: String?,
    sourceSet: String?,
    excludeBuildscript: Boolean,
    dependencyFilter: Regex?,
    cutToDirect: Boolean,
    withoutUpdateData: Boolean
): ProjectNarrowing {
    // The init script's checks, in its order: the configuration, then the source set.
    if (configuration != null && configurations.none { it.name == configuration }) {
        return if (printedFor.printsEveryConfiguration(configuration.startsWith(BUILDSCRIPT_PREFIX))) ProjectNarrowing.LeftOut else ProjectNarrowing.Unknown
    }
    // The init script prints every source set of a project, whatever it was asked, so a missing one is missing from the project.
    val sourceSetConfigurations = if (sourceSet == null || sourceSet == BUILDSCRIPT_SOURCE_SET) {
        null
    } else {
        printedSourceSets.selectSourceSet(sourceSet)?.toSet() ?: return ProjectNarrowing.LeftOut
    }

    var printed = configurations.filter { isPrinted(it.name, configuration, sourceSet, sourceSetConfigurations, excludeBuildscript) }
    if (cutToDirect) {
        printed = printed.map { config -> config.copy(dependencies = config.dependencies.map { it.copy(children = emptyList()) }) }
    }
    if (withoutUpdateData) {
        val withoutUpdates = IdentityHashMap<GradleDependency, GradleDependency>()
        printed = printed.map { config -> config.copy(dependencies = config.dependencies.map { it.withoutUpdateData(withoutUpdates) }) }
    }
    // A filter with nothing to match, or that matches nothing, is a message only the init script writes.
    if (dependencyFilter != null && !printed.anyDependencyMatches(dependencyFilter)) return ProjectNarrowing.LeftOut

    return ProjectNarrowing.Printed(
        copy(
            configurations = printed,
            updateCheckFailures = if (withoutUpdateData) emptyMap() else updateCheckFailures
        )
    )
}

/** Whether a report printed for these options holds every configuration of each project it printed, of the plugins' or of the project's own. */
private fun DependencyRequestOptions.printsEveryConfiguration(buildscript: Boolean): Boolean =
    configuration == null && if (buildscript) (sourceSet == null && !excludeBuildscript) || sourceSet == "buildscript" else sourceSet == null

/** The init script's choice of a source set's configurations: a `kotlin:` name takes the Kotlin one, a plain name the Java one before the Kotlin one. */
private fun Map<String, List<String>>.selectSourceSet(name: String): List<String>? =
    if (name.startsWith("kotlin:")) this[name] else this[name] ?: this["kotlin:$name"]

/** The init script's rule for which configurations it prints. */
private fun isPrinted(name: String, configuration: String?, sourceSet: String?, sourceSetConfigurations: Set<String>?, excludeBuildscript: Boolean): Boolean =
    if (name.startsWith(BUILDSCRIPT_PREFIX)) {
        (sourceSet == null || sourceSet == BUILDSCRIPT_SOURCE_SET) &&
            if (configuration == null) !excludeBuildscript || sourceSet == BUILDSCRIPT_SOURCE_SET else configuration == name
    } else {
        sourceSet != BUILDSCRIPT_SOURCE_SET && configuration?.startsWith(BUILDSCRIPT_PREFIX) != true &&
            (configuration == null || configuration == name) &&
            (sourceSetConfigurations == null || name in sourceSetConfigurations)
    }

// Repeated dependencies share one object, so each is visited once.

private fun List<GradleConfigurationDependencies>.anyDependencyMatches(filter: Regex): Boolean {
    val seen = Collections.newSetFromMap(IdentityHashMap<GradleDependency, Boolean>())
    val stack = ArrayDeque(flatMap { it.dependencies })
    while (stack.isNotEmpty()) {
        val dependency = stack.removeLast()
        if (!seen.add(dependency)) continue
        if (dependency.canonicalCoordinateCandidates().any(filter::matches)) return true
        stack.addAll(dependency.children)
    }
    return false
}

/** As a run without an update check prints it. */
private fun GradleDependency.withoutUpdateData(done: IdentityHashMap<GradleDependency, GradleDependency>): GradleDependency =
    done[this] ?: copy(latestVersion = null, updatesChecked = false, children = children.map { it.withoutUpdateData(done) }).also { done[this] = it }
