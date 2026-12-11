package dev.rnett.gradle.mcp.dependencies

import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.dependencies.model.GradleConfigurationDependencies
import dev.rnett.gradle.mcp.dependencies.model.GradleDependency
import dev.rnett.gradle.mcp.dependencies.model.GradleDependencyReport
import dev.rnett.gradle.mcp.dependencies.model.GradleProjectDependencies
import dev.rnett.gradle.mcp.dependencies.model.GradleRepository
import dev.rnett.gradle.mcp.dependencies.model.GradleSourceSetDependencies
import dev.rnett.gradle.mcp.dependencies.model.GradleSourceSetDependencyReport
import dev.rnett.gradle.mcp.gradle.GradleInvocationArguments
import dev.rnett.gradle.mcp.gradle.GradleProjectRoot
import dev.rnett.gradle.mcp.gradle.GradleProvider
import dev.rnett.gradle.mcp.gradle.build.BoundedWait
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import dev.rnett.gradle.mcp.gradle.build.FinishedBuild
import dev.rnett.gradle.mcp.gradle.build.RunningBuild
import dev.rnett.gradle.mcp.gradle.build.awaitFinishedStoppingOnCancel
import dev.rnett.gradle.mcp.tools.InitScriptNames
import org.slf4j.LoggerFactory
import kotlin.time.Duration

/**
 * Service that orchestrates retrieving dependency and repository information from a Gradle build
 * using the dependencies-report init script + custom report task, and parses the structured
 * stdout produced by that task into strongly-typed models.
 */
interface GradleDependencyService {
    /**
     * Get dependencies for the project.
     *
     * @param projectRoot The root of the Gradle project.
     * @param projectPath The Gradle path of the project to get dependencies for (e.g. ":", ":subproject"). If null, all projects are included.
     * @param options The options for the dependency request.
     */
    context(progress: ProgressReporter)
    suspend fun getDependencies(
        projectRoot: GradleProjectRoot,
        projectPath: String? = null,
        options: DependencyRequestOptions = DependencyRequestOptions()
    ): GradleDependencyReport

    /**
     * Runs the dependency report for `inspect_dependencies` and returns it as the init script printed it, before the server narrows it
     * with [narrowDependencyReport], so that a kept report can answer narrower questions.
     *
     * @param projectPath The Gradle path of the project to report, or null for every project of the build.
     * @param handOffAfter how long to wait on the report's run before returning its Build ID and leaving it running, or null to wait until it finishes.
     */
    context(progress: ProgressReporter)
    suspend fun runDependencyReport(
        projectRoot: GradleProjectRoot,
        projectPath: String?,
        options: DependencyRequestOptions,
        handOffAfter: Duration?
    ): BoundedWait<PrintedDependencyReport>

    /**
     * Runs the custom dependency report task and returns a parsed [GradleSourceSetDependencyReport].
     *
     * @param projectRoot the Gradle project root
     * @param sourceSetPath the absolute Gradle path of the source set, e.g. :my:project:foo:main
     * @param dependency optional dependency coordinate filter
     * @param fresh whether to force a fresh resolution
     */
    context(progress: ProgressReporter)
    suspend fun getSourceSetDependencies(
        projectRoot: GradleProjectRoot,
        sourceSetPath: String,
        dependency: String? = null,
        fresh: Boolean = false
    ): GradleSourceSetDependencyReport

    /**
     * Runs the custom dependency report task and returns a parsed [GradleConfigurationDependencies].
     *
     * @param projectRoot the Gradle project root
     * @param configurationPath the absolute Gradle path of the configuration, e.g. :my:project:foo:main
     * @param dependency optional dependency coordinate filter
     * @param fresh whether to force a fresh resolution
     */
    context(progress: ProgressReporter)
    suspend fun getConfigurationDependencies(
        projectRoot: GradleProjectRoot,
        configurationPath: String,
        dependency: String? = null,
        fresh: Boolean = false
    ): GradleConfigurationDependencies

    /**
     * Download sources for all dependencies in the project.
     *
     * @param projectRoot the Gradle project root
     * @param dependency optional dependency coordinate filter
     * @param fresh whether to force a fresh resolution
     */
    context(progress: ProgressReporter)
    suspend fun downloadAllSources(projectRoot: GradleProjectRoot, dependency: String? = null, fresh: Boolean = false): GradleDependencyReport

    /**
     * Download sources for all dependencies in a specific project.
     *
     * @param projectRoot the Gradle project root
     * @param projectPath the Gradle path of the project
     * @param dependency optional dependency coordinate filter
     * @param fresh whether to force a fresh resolution
     */
    context(progress: ProgressReporter)
    suspend fun downloadProjectSources(
        projectRoot: GradleProjectRoot,
        projectPath: String,
        dependency: String? = null,
        fresh: Boolean = false,
        includeInternal: Boolean = false
    ): GradleProjectDependencies

    context(progress: ProgressReporter)
    suspend fun downloadConfigurationSources(
        projectRoot: GradleProjectRoot,
        configurationPath: String,
        dependency: String? = null,
        fresh: Boolean = false,
        includeInternal: Boolean = false
    ): GradleConfigurationDependencies

    context(progress: ProgressReporter)
    suspend fun downloadSourceSetSources(
        projectRoot: GradleProjectRoot,
        sourceSetPath: String,
        dependency: String? = null,
        fresh: Boolean = false,
        includeInternal: Boolean = false
    ): GradleSourceSetDependencyReport
}

private class MutableDep(
    val id: String,
    val group: String?,
    val name: String,
    val version: String?,
    val variant: String? = null,
    val capabilities: List<String> = emptyList(),
    val latestVersion: String? = null,
    val isDirect: Boolean = false,
    val fromConfiguration: String? = null,
    val reason: String?,
    val commonComponentId: String? = null,
    val sourcesFile: String? = null,
    val updatesChecked: Boolean = false,
    val children: MutableList<MutableDep> = mutableListOf()
) {
    fun toImmutable(
        knownChildren: Map<Triple<String, String?, List<String>>, List<GradleDependency>>,
        visited: Set<Triple<String, String?, List<String>>> = emptySet()
    ): GradleDependency {
        val key = Triple(id, variant, capabilities)
        val immutableChildren = if (key in visited) {
            emptyList()
        } else if (children.isEmpty() && key in knownChildren) {
            knownChildren[key] ?: emptyList()
        } else {
            children.map { it.toImmutable(knownChildren, visited + key) }
        }
        return GradleDependency(
            id = id,
            group = group,
            name = name,
            version = version,
            variant = variant,
            capabilities = capabilities,
            latestVersion = latestVersion,
            isDirect = isDirect,
            fromConfiguration = fromConfiguration,
            reason = reason,
            commonComponentId = commonComponentId,
            sourcesFile = sourcesFile?.let { kotlin.io.path.Path(it) },
            updatesChecked = updatesChecked,
            children = immutableChildren
        )
    }
}

private class MutableConfig(
    val name: String,
    val description: String?,
    val isResolvable: Boolean,
    val extendsFrom: List<String> = emptyList(),
    val isInternal: Boolean = false,
    val resolutionFailure: String? = null,
    val topLevelDeps: MutableList<MutableDep> = mutableListOf()
)

private class MutableProject(
    val path: String,
    val sourceSets: MutableList<GradleSourceSetDependencies> = mutableListOf(),
    val repositories: MutableList<GradleRepository> = mutableListOf(),
    val configurations: MutableList<MutableConfig> = mutableListOf(),
    var jdkHome: String? = null,
    var jdkVersion: String? = null,
    val updateCheckFailures: MutableMap<String, String> = linkedMapOf(),
    // By the name the init script printed, which keeps a Java source set apart from a Kotlin one of the same name.
    val printedSourceSets: MutableMap<String, List<String>> = linkedMapOf()
)

class DefaultGradleDependencyService(
    private val gradle: GradleProvider
) : GradleDependencyService {

    companion object {
        private val LOGGER = LoggerFactory.getLogger(DefaultGradleDependencyService::class.java)
        const val BUILDSCRIPT_SOURCE_SET = "__mcp_buildscript__"

        fun normalizeProjectPath(path: String?): String {
            if (path.isNullOrEmpty() || path == ":") return ":"
            return if (path.startsWith(':')) path else ":$path"
        }

        /** Undoes the init script's `encodeMultilineField`, which writes `%`, `|` and line breaks as `%XX`. */
        private fun decodeMultilineField(text: String): String = buildString {
            var i = 0
            while (i < text.length) {
                val code = if (text[i] == '%' && i + 2 < text.length) text.substring(i + 1, i + 3).toIntOrNull(16) else null
                if (code != null) {
                    append(code.toChar())
                    i += 3
                } else {
                    append(text[i])
                    i++
                }
            }
        }
    }

    private class ProjectParser(val path: String) {
        companion object {
            private const val PROJECT_PATH_INDEX = 1
            private const val PROJECT_DISPLAY_NAME_INDEX = 2

            private const val REPOSITORY_NAME_INDEX = 1
            private const val REPOSITORY_URL_INDEX = 2

            private const val SOURCESET_NAME_INDEX = 1
            private const val SOURCESET_CONFIGS_INDEX = 2
            private const val SOURCESET_IS_JVM_INDEX = 3

            private const val JDK_HOME_INDEX = 1
            private const val JDK_VERSION_INDEX = 2

            private const val UPDATE_CHECK_FAILURE_MODULE_INDEX = 1
            private const val UPDATE_CHECK_FAILURE_REASON_INDEX = 2

            private const val CONFIGURATION_NAME_INDEX = 1
            private const val CONFIGURATION_RESOLVABLE_INDEX = 2
            private const val CONFIGURATION_EXTENDS_FROM_INDEX = 3
            private const val CONFIGURATION_DESCRIPTION_INDEX = 4
            private const val CONFIGURATION_IS_INTERNAL_INDEX = 5
            private const val CONFIGURATION_RESOLUTION_FAILURE_INDEX = 6

            private const val DEP_DEPTH_INDEX = 1
            private const val DEP_ID_INDEX = 2
            private const val DEP_GROUP_INDEX = 3
            private const val DEP_NAME_INDEX = 4
            private const val DEP_VERSION_INDEX = 5
            private const val DEP_REASON_INDEX = 6
            private const val DEP_LATEST_VERSION_INDEX = 7
            private const val DEP_IS_DIRECT_INDEX = 8
            private const val DEP_VARIANT_INDEX = 9
            private const val DEP_CAPABILITIES_INDEX = 10
            private const val DEP_FROM_CONFIGURATION_INDEX = 11
            private const val DEP_SOURCES_FILE_INDEX = 12
            private const val DEP_UPDATES_CHECKED_INDEX = 13
            private const val DEP_COMMON_ID_INDEX = 14
        }
        val project = MutableProject(path)
        var currentConfig: MutableConfig? = null
        val depStack = ArrayDeque<MutableDep>()

        fun parseLine(type: String, parts: List<String>) {
            when (type) {
                "PROJECT" -> {
                    currentConfig = null
                    depStack.clear()
                }

                "REPOSITORY" -> {
                    val name = parts.getOrNull(REPOSITORY_NAME_INDEX).orEmpty()
                    val url = parts.getOrNull(REPOSITORY_URL_INDEX)?.ifBlank { null }
                    project.repositories.add(GradleRepository(name, url))
                }

                "SOURCESET" -> {
                    val name = parts.getOrNull(SOURCESET_NAME_INDEX).orEmpty()
                    val mappedName = when {
                        name == BUILDSCRIPT_SOURCE_SET -> "buildscript"
                        name.startsWith("kotlin:") -> name.substringAfter("kotlin:")
                        else -> name
                    }
                    val configs = parts.getOrNull(SOURCESET_CONFIGS_INDEX)?.takeIf { it.isNotEmpty() }?.split(",")?.map { it.trim() }
                        ?: emptyList()
                    val isJvm = parts.getOrNull(SOURCESET_IS_JVM_INDEX)?.toBooleanStrictOrNull() ?: (mappedName == "buildscript")
                    project.printedSourceSets[name] = configs
                    val existingIndex = project.sourceSets.indexOfFirst { it.name == mappedName }
                    if (existingIndex == -1) {
                        project.sourceSets.add(GradleSourceSetDependencies(mappedName, configs, isJvm))
                    } else {
                        val existing = project.sourceSets[existingIndex]
                        project.sourceSets[existingIndex] = existing.copy(
                            configurations = (existing.configurations + configs).distinct(),
                            isJvm = existing.isJvm || isJvm
                        )
                    }
                }

                "CONFIGURATION" -> {
                    val name = parts.getOrNull(CONFIGURATION_NAME_INDEX).orEmpty()
                    val resolvable = parts.getOrNull(CONFIGURATION_RESOLVABLE_INDEX)?.toBooleanStrictOrNull() ?: false
                    val extendsFrom = parts.getOrNull(CONFIGURATION_EXTENDS_FROM_INDEX)?.takeIf { it.isNotEmpty() }?.split(",")?.map { it.trim() }
                        ?: emptyList()
                    val desc = parts.getOrNull(CONFIGURATION_DESCRIPTION_INDEX)?.ifBlank { null }
                    val isInternal = parts.getOrNull(CONFIGURATION_IS_INTERNAL_INDEX)?.toBooleanStrictOrNull() ?: false
                    val resolutionFailure = parts.getOrNull(CONFIGURATION_RESOLUTION_FAILURE_INDEX)?.ifBlank { null }?.let(::decodeMultilineField)
                    val config = MutableConfig(name, desc, resolvable, extendsFrom, isInternal, resolutionFailure)
                    currentConfig = config
                    project.configurations.add(config)
                    depStack.clear()
                }

                "JDK" -> {
                    val jdkHome = parts.getOrNull(JDK_HOME_INDEX)?.ifBlank { null }
                    val jdkVersion = parts.getOrNull(JDK_VERSION_INDEX)?.ifBlank { null }
                    project.jdkHome = jdkHome
                    project.jdkVersion = jdkVersion
                }

                "UPDATE_CHECK_FAILURE" -> {
                    val module = parts.getOrNull(UPDATE_CHECK_FAILURE_MODULE_INDEX)?.ifBlank { null } ?: return
                    val reason = parts.getOrNull(UPDATE_CHECK_FAILURE_REASON_INDEX).orEmpty()
                    project.updateCheckFailures.putIfAbsent(module, decodeMultilineField(reason))
                }

                "DEP" -> {
                    val config = currentConfig ?: return

                    val depthMarkers = parts.getOrNull(DEP_DEPTH_INDEX).orEmpty()
                    val level = depthMarkers.count { it == '*' }

                    val id = parts.getOrNull(DEP_ID_INDEX).orEmpty()
                    val group = parts.getOrNull(DEP_GROUP_INDEX)?.ifBlank { null }
                    val name = parts.getOrNull(DEP_NAME_INDEX).orEmpty()
                    val version = parts.getOrNull(DEP_VERSION_INDEX)?.ifBlank { null }
                    val reason = parts.getOrNull(DEP_REASON_INDEX)?.ifBlank { null }?.let(::decodeMultilineField)

                    val latestVersion = parts.getOrNull(DEP_LATEST_VERSION_INDEX)?.ifBlank { null }
                    val isDirect = parts.getOrNull(DEP_IS_DIRECT_INDEX)?.toBooleanStrictOrNull() ?: false

                    val variant = parts.getOrNull(DEP_VARIANT_INDEX)?.ifBlank { null }
                    val capabilities = parts.getOrNull(DEP_CAPABILITIES_INDEX)?.takeIf { it.isNotBlank() }?.split(",") ?: emptyList()
                    val fromConfiguration = parts.getOrNull(DEP_FROM_CONFIGURATION_INDEX)?.ifBlank { null }
                    val sourcesFile = parts.getOrNull(DEP_SOURCES_FILE_INDEX)?.ifBlank { null }
                    val updatesChecked = parts.getOrNull(DEP_UPDATES_CHECKED_INDEX)?.toBooleanStrictOrNull() ?: false
                    val commonComponentId = parts.getOrNull(DEP_COMMON_ID_INDEX)?.ifBlank { null }

                    while (depStack.size >= level) depStack.removeLast()

                    val node = MutableDep(
                        id = id,
                        group = group,
                        name = name,
                        version = version,
                        variant = variant,
                        capabilities = capabilities,
                        latestVersion = latestVersion,
                        isDirect = isDirect,
                        fromConfiguration = fromConfiguration,
                        reason = reason,
                        commonComponentId = commonComponentId,
                        sourcesFile = sourcesFile,
                        updatesChecked = updatesChecked
                    )
                    if (depStack.isEmpty()) {
                        config.topLevelDeps.add(node)
                    } else {
                        depStack.last().children.add(node)
                    }

                    depStack.addLast(node)
                }
            }
        }
    }


    context(progress: ProgressReporter)
    override suspend fun getDependencies(
        projectRoot: GradleProjectRoot,
        projectPath: String?,
        options: DependencyRequestOptions
    ): GradleDependencyReport {
        val finished = startReport(projectRoot, projectPath, options).awaitFinishedStoppingOnCancel()
        return narrowDependencyReport(parseStructuredOutput(reportOutput(finished)), options)
    }

    context(progress: ProgressReporter)
    override suspend fun runDependencyReport(
        projectRoot: GradleProjectRoot,
        projectPath: String?,
        options: DependencyRequestOptions,
        handOffAfter: Duration?
    ): BoundedWait<PrintedDependencyReport> {
        val running = startReport(projectRoot, projectPath, options)
        val finished = running.awaitFinishedStoppingOnCancel(handOffAfter) ?: return BoundedWait.HandedOff(running.id)
        return BoundedWait.Finished(parsePrintedReport(reportOutput(finished)))
    }

    /** Starts the report's Gradle run. */
    context(progress: ProgressReporter)
    private fun startReport(
        projectRoot: GradleProjectRoot,
        projectPath: String?,
        options: DependencyRequestOptions
    ): RunningBuild {
        progress.report(0.0, 1.0, "Preparing dependency report...")
        val dependencyFilter = normalizeDependencyFilter(options.dependency)
        // An invalid filter fails before the build starts.
        dependencyFilter?.let(::Regex)
        options.versionFilter?.let(::Regex)
        // Prepare invocation args: include the init script and arguments
        var args = GradleInvocationArguments.DEFAULT
            .withInitScript(InitScriptNames.DEPENDENCIES_REPORT)

        val additional = mutableListOf<String>()
        if (options.fresh) {
            additional += "--refresh-dependencies"
        }

        // Append custom dependency report task
        val task = if (projectPath != null) {
            val normalizedPath = normalizeProjectPath(projectPath)
            if (normalizedPath == ":") ":mcpDependencyReport"
            else "$normalizedPath:mcpDependencyReport"
        } else {
            "mcpDependencyReport"
        }
        additional += task

        fun addProp(name: String, value: Any?) {
            if (value is Boolean && value) {
                additional += "-Pmcp.$name=true"
            } else if (value is String && value.isNotBlank()) {
                val targetValue = if (name == "sourceSet" && value == "buildscript") BUILDSCRIPT_SOURCE_SET else value
                additional += "-Pmcp.$name=$targetValue"
            }
        }

        addProp("configuration", options.configuration)
        addProp("sourceSet", options.sourceSet)
        addProp("dependencyFilter", dependencyFilter)
        addProp("checkUpdates", options.checkUpdates)
        addProp("versionFilter", options.versionFilter)
        addProp("stableOnly", options.stableOnly)
        addProp("onlyDirect", options.onlyDirect)
        addProp("downloadSources", options.downloadSources)
        addProp("excludeBuildscript", options.excludeBuildscript)
        addProp("skipUnmatchedProjects", options.skipUnmatchedProjects && projectPath == null)
        addProp("skipJdk", !options.detectJdk)

        args = args.copy(additionalArguments = args.additionalArguments + additional)

        return gradle.runBuild(
            projectRoot = projectRoot,
            args = args,
            stdoutLineHandler = { /* captured via RunningBuild.consoleOutput; handlers optional */ },
            stderrLineHandler = { /* same */ },
            progress = progress
        )
    }

    /** The finished report's console output, or the failure it ended with. */
    private fun reportOutput(finished: FinishedBuild): String {
        if (finished.outcome is BuildOutcome.Failed) {
            val failure = (finished.outcome as BuildOutcome.Failed).failures.firstOrNull()
            val allMessages = failure?.flatten()?.mapNotNull { it.message }?.joinToString("; ") ?: "Unknown error"
            throw IllegalStateException("Gradle build failed: $allMessages")
        }
        // A canceled report is never trustworthy: partial emission is silent truncation, and an empty
        // report masquerades as the graph. Fail unconditionally so no caller parses a canceled build.
        // Placed once in this funnel so every entry point (source-set/configuration plus the
        // download*Sources family) inherits the same explicit cancellation error.
        if (finished.outcome is BuildOutcome.Canceled) {
            throw IllegalStateException(
                "The dependency-report build was canceled, so its output cannot be trusted. " +
                    "Re-run the dependency inspection; pass checkUpdates=true when an authoritative newer-version check is needed."
            )
        }

        return finished.consoleOutput.toString()
    }

    context(progress: ProgressReporter)
    override suspend fun getSourceSetDependencies(
        projectRoot: GradleProjectRoot,
        sourceSetPath: String,
        dependency: String?,
        fresh: Boolean
    ): GradleSourceSetDependencyReport {
        return getSourceSetDependencies(projectRoot, sourceSetPath, DependencyRequestOptions(dependency = dependency, fresh = fresh))
    }

    context(progress: ProgressReporter)
    private suspend fun getSourceSetDependencies(
        projectRoot: GradleProjectRoot,
        sourceSetPath: String,
        options: DependencyRequestOptions
    ): GradleSourceSetDependencyReport {
        val lastColon = sourceSetPath.lastIndexOf(':')
        require(lastColon != -1) { "sourceSetPath must be an absolute Gradle path (e.g. :project:foo:main)" }
        val projectPath = normalizeProjectPath(if (lastColon == 0) ":" else sourceSetPath.substring(0, lastColon))
        val sourceSetName = sourceSetPath.substring(lastColon + 1)
        val internalSourceSetName = if (sourceSetName == "buildscript") BUILDSCRIPT_SOURCE_SET else sourceSetName

        val report = getDependencies(
            projectRoot,
            projectPath = projectPath,
            options = options.copy(
                sourceSet = internalSourceSetName
            )
        )
        val project = report.projects.find { it.path == projectPath }
            ?: throw IllegalArgumentException("Project not found in report: $projectPath")

        val sourceSet = project.sourceSets.find { it.name == sourceSetName }
            ?: throw IllegalArgumentException("Source set not found in project $projectPath: $sourceSetName. Available: ${project.sourceSets.map { it.name }}")

        val configs = project.configurations.filter { it.name in sourceSet.configurations }
        val repositories = project.repositories

        return GradleSourceSetDependencyReport(
            name = sourceSetName,
            configurations = configs,
            repositories = repositories,
            isJvm = sourceSet.isJvm
        )
    }

    context(progress: ProgressReporter)
    override suspend fun getConfigurationDependencies(
        projectRoot: GradleProjectRoot,
        configurationPath: String,
        dependency: String?,
        fresh: Boolean
    ): GradleConfigurationDependencies {
        return getConfigurationDependencies(projectRoot, configurationPath, DependencyRequestOptions(dependency = dependency, fresh = fresh))
    }

    context(progress: ProgressReporter)
    private suspend fun getConfigurationDependencies(
        projectRoot: GradleProjectRoot,
        configurationPath: String,
        options: DependencyRequestOptions
    ): GradleConfigurationDependencies {
        val lastColon = configurationPath.lastIndexOf(':')
        require(lastColon != -1) { "configurationPath must be an absolute Gradle path (e.g. :project:foo:implementation)" }

        val parsedProject = normalizeProjectPath(if (lastColon == 0) ":" else configurationPath.substring(0, lastColon))
        val parsedName = configurationPath.substring(lastColon + 1)

        // Disambiguate the virtual buildscript configuration namespace from ordinary project paths.
        val (projectPath, configurationName) = if (parsedProject.endsWith(":buildscript")) {
            val p = if (parsedProject == ":buildscript") ":" else parsedProject.substring(0, parsedProject.length - ":buildscript".length)
            p to "buildscript:$parsedName"
        } else {
            parsedProject to parsedName
        }

        val report = getDependencies(
            projectRoot,
            projectPath = projectPath,
            options = options.copy(
                configuration = configurationName
            )
        )

        val project = report.projects.find { it.path == projectPath }
        val config = project?.configurations?.find { it.name == configurationName }

        if (config != null) return config

        // If the path belongs to a real project named buildscript, prefer the real project/configuration.
        val realProject = report.projects.find { it.path == parsedProject }
        val realConfig = realProject?.configurations?.find { it.name == parsedName }

        if (realConfig != null) return realConfig

        throw IllegalArgumentException("Configuration not found in project ${projectPath}: $configurationName (also checked $parsedProject:$parsedName)")
    }

    context(progress: ProgressReporter)
    override suspend fun downloadAllSources(projectRoot: GradleProjectRoot, dependency: String?, fresh: Boolean): GradleDependencyReport {
        return getDependencies(
            projectRoot = projectRoot,
            options = DependencyRequestOptions(
                dependency = dependency,
                downloadSources = true,
                excludeBuildscript = true,
                fresh = fresh
            )
        )
    }

    context(progress: ProgressReporter)
    override suspend fun downloadProjectSources(
        projectRoot: GradleProjectRoot,
        projectPath: String,
        dependency: String?,
        fresh: Boolean,
        includeInternal: Boolean
    ): GradleProjectDependencies {
        val normalizedPath = normalizeProjectPath(projectPath)
        val report = getDependencies(
            projectRoot = projectRoot,
            projectPath = normalizedPath,
            options = DependencyRequestOptions(
                dependency = dependency,
                downloadSources = true,
                excludeBuildscript = true,
                fresh = fresh,
                includeInternal = includeInternal
            )
        )
        return report.projects.find { it.path == normalizedPath }
            ?: throw IllegalArgumentException("Project not found in report: $normalizedPath")
    }

    context(progress: ProgressReporter)
    override suspend fun downloadConfigurationSources(
        projectRoot: GradleProjectRoot,
        configurationPath: String,
        dependency: String?,
        fresh: Boolean,
        includeInternal: Boolean
    ): GradleConfigurationDependencies {
        return getConfigurationDependencies(
            projectRoot = projectRoot,
            configurationPath = configurationPath,
            options = DependencyRequestOptions(
                dependency = dependency,
                downloadSources = true,
                excludeBuildscript = false, // Design Decision 3: Inclusion is handled by configuration target
                fresh = fresh,
                includeInternal = includeInternal
            )
        )
    }

    context(progress: ProgressReporter)
    override suspend fun downloadSourceSetSources(
        projectRoot: GradleProjectRoot,
        sourceSetPath: String,
        dependency: String?,
        fresh: Boolean,
        includeInternal: Boolean
    ): GradleSourceSetDependencyReport {
        return getSourceSetDependencies(
            projectRoot = projectRoot,
            sourceSetPath = sourceSetPath,
            options = DependencyRequestOptions(
                dependency = dependency,
                downloadSources = true,
                excludeBuildscript = false, // Design Decision 3: Inclusion is handled by virtual source set target
                fresh = fresh,
                includeInternal = includeInternal
            )
        )
    }

    private val structuredFieldSeparator = Regex("(?<!\\\\)\\|")

    private fun parseStructuredFields(data: String): List<String> =
        data.split(structuredFieldSeparator).map { it.replace("\\|", "|").trim() }

    internal fun parseStructuredOutput(output: String): GradleDependencyReport = parse(output, knownChildrenPerConfiguration = false).report

    /**
     * Parses a report for `inspect_dependencies`, where a repeated dependency takes the dependencies listed under its first appearance
     * in its own configuration, so a configuration parses the same whichever others the report printed beside it.
     */
    internal fun parsePrintedReport(output: String): PrintedDependencyReport = parse(output, knownChildrenPerConfiguration = true)

    // The source tools keep a repeated dependency's children from its first appearance anywhere in the report, as they always have.
    private fun parse(output: String, knownChildrenPerConfiguration: Boolean): PrintedDependencyReport {
        // Projects and their skip messages are sorted by path because parallel or isolated report tasks print them in any order.
        val projectParsers = sortedMapOf<String, ProjectParser>()
        val notes = mutableListOf<String>()
        // The message each project left out of a run across the build would have failed with, by project path.
        val skipped = sortedMapOf<String, String>()

        val marker = "[gradle-mcp] [DEPENDENCIES]"

        output.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (!line.startsWith(marker)) return@forEach

            val data = line.substringAfter(marker).trim()
            if (data.isEmpty()) return@forEach

            val fields = parseStructuredFields(data)
            val type = fields.firstOrNull().orEmpty().uppercase()
            if (type !in setOf("PROJECT", "REPOSITORY", "SOURCESET", "CONFIGURATION", "DEP", "JDK", "NOTE", "UPDATE_CHECK_FAILURE", "SKIPPED")) return@forEach

            val parts = fields.drop(1)
            val rawProjectPath = parts.getOrNull(0).orEmpty()
            val projectPath = if (rawProjectPath.isBlank()) ":" else rawProjectPath

            if (type == "NOTE") {
                notes.add(parts.drop(1).joinToString("|"))
                return@forEach
            }
            if (type == "SKIPPED") {
                skipped.putIfAbsent(projectPath, decodeMultilineField(parts.getOrNull(1).orEmpty()))
                return@forEach
            }

            projectParsers.getOrPut(projectPath) { ProjectParser(projectPath) }.parseLine(type, parts)
        }

        val projects = projectParsers.filterKeys { it !in skipped }.values.map { it.project }
        if (projects.isEmpty() && skipped.isNotEmpty()) {
            throw IllegalArgumentException(skipped.values.joinToString("\n"))
        }

        fun knownChildrenOf(configurations: List<MutableConfig>): Map<Triple<String, String?, List<String>>, List<GradleDependency>> {
            val knownChildren = mutableMapOf<Triple<String, String?, List<String>>, List<GradleDependency>>()
            val visited = mutableSetOf<Triple<String, String?, List<String>>>()
            fun recordKnown(dep: MutableDep) {
                val key = Triple(dep.id, dep.variant, dep.capabilities)
                if (!visited.add(key)) return

                if (dep.children.isNotEmpty() && key !in knownChildren) {
                    knownChildren[key] = dep.children.map { it.toImmutable(emptyMap()) }
                }
                dep.children.forEach { recordKnown(it) }
            }
            configurations.forEach { c -> c.topLevelDeps.forEach { recordKnown(it) } }
            return knownChildren
        }

        val reportKnownChildren = if (knownChildrenPerConfiguration) emptyMap() else knownChildrenOf(projects.flatMap { it.configurations })

        val report = GradleDependencyReport(
            projects = projects.map { p ->
                GradleProjectDependencies(
                    p.path,
                    p.sourceSets.toList(),
                    p.repositories.toList(),
                    p.configurations.map { c ->
                        val knownChildren = if (knownChildrenPerConfiguration) knownChildrenOf(listOf(c)) else reportKnownChildren
                        GradleConfigurationDependencies(
                            c.name,
                            c.description,
                            c.isResolvable,
                            c.extendsFrom,
                            c.topLevelDeps.map { it.toImmutable(knownChildren) },
                            c.isInternal,
                            c.resolutionFailure
                        )
                    },
                    jdkHome = p.jdkHome,
                    jdkVersion = p.jdkVersion,
                    updateCheckFailures = p.updateCheckFailures.toMap()
                )
            },
            notes = notes
        )
        return PrintedDependencyReport(report, projects.associate { it.path to it.printedSourceSets.toMap() })
    }
}
