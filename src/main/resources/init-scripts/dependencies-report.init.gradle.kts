import org.gradle.api.DefaultTask
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask

class McpRepositoryData(
    val name: String,
    val url: String
) : java.io.Serializable

class McpConfigurationMetadata(
    val name: String,
    val description: String?,
    val isCanBeResolved: Boolean,
    val extendsFrom: ArrayList<String>,
    val declaredDependencies: HashSet<Pair<String?, String>>,
    val isInternal: Boolean
) : java.io.Serializable

class McpSourceSetMetadata(
    val configurations: ArrayList<String>,
    val isJvm: Boolean
) : java.io.Serializable

class McpResolvedComponent(
    val id: String,
    val group: String,
    val name: String,
    val version: String,
    val selectionReason: String,
    val variants: HashMap<String, McpResolvedVariant>,
    val commonComponentId: String? = null
) : java.io.Serializable

class McpResolvedVariant(
    val name: String,
    val capabilities: ArrayList<String>,
    val dependencies: ArrayList<McpResolvedDependency>
) : java.io.Serializable

class McpResolvedDependency(
    val requested: String,
    val selectedId: String?,
    val variantName: String?,
    val failure: String?
) : java.io.Serializable

class McpResolvedGraph(
    val rootId: String,
    val rootVariantName: String?,
    val rootDependencies: ArrayList<McpResolvedDependency>,
    val components: HashMap<String, McpResolvedComponent>
) : java.io.Serializable

class McpConfigurationResolution(
    val graphs: HashMap<String, McpResolvedGraph>,
    // Gradle's reason, by configuration name, for each configuration whose resolution threw as a whole.
    val failures: HashMap<String, String>
)

class McpUpdateCheck(
    // Latest version, by `group:name`.
    val latestVersions: Map<String, String>,
    // Gradle's reason, by `group:name`, for each candidate whose check failed.
    val failures: Map<String, String>
)

@UntrackedTask(because = "Reporting task")
abstract class McpDependencyReportTask : DefaultTask() {
    companion object {
        const val BUILDSCRIPT_PREFIX = "buildscript:"
        const val BUILDSCRIPT_SOURCE_SET = "__mcp_buildscript__"
        const val KMP_METADATA_CONFIGURATION_SUFFIX = "DependenciesMetadata"

        fun normalizeDependencyFilter(filter: String?): String? = filter?.takeIf { it.isNotBlank() }

        // The script compiles against the project's Gradle: `ProjectDependency.getPath` arrived in 8.11, and `getDependencyProject`, the only route before it, is gone in 9.
        private val projectDependencyGetPath = org.gradle.api.artifacts.ProjectDependency::class.java.methods
            .firstOrNull { it.name == "getPath" && it.parameterCount == 0 }

        fun projectDependencyPath(dependency: org.gradle.api.artifacts.ProjectDependency): String =
            if (projectDependencyGetPath != null) projectDependencyGetPath.invoke(dependency) as String
            else (dependency.javaClass.getMethod("getDependencyProject").invoke(dependency) as Project).path

        fun matchesAnyDependencyCoordinate(regex: Regex, coordinates: Iterable<String>): Boolean =
            coordinates.any { regex.matches(it) }

        private val PRE_RELEASE_WORDS = setOf("alpha", "beta", "milestone", "rc", "cr", "preview", "pre", "snapshot", "canary", "dev", "eap", "ea", "nightly")

        // Maven's shorthands, which count only when a number follows with no separator (`-M1`, `b2`), so `2.4.0a` and `1-m` stay releases.
        private val PRE_RELEASE_SHORTHANDS = setOf("a", "b", "m")
        private val VERSION_PART = Regex("[0-9]+|[A-Za-z]+")

        fun isPreReleaseVersion(version: String): Boolean = VERSION_PART.findAll(version).any { part ->
            val word = part.value.lowercase()
            word in PRE_RELEASE_WORDS || (word in PRE_RELEASE_SHORTHANDS && version.getOrNull(part.range.last + 1)?.isDigit() == true)
        }

        fun canonicalDependencyCoordinate(group: String?, name: String, version: String?, variant: String? = null): String = buildString {
            group?.takeIf { it.isNotBlank() }?.let {
                append(it)
                append(':')
            }
            append(name)
            version?.takeIf { it.isNotBlank() }?.let {
                append(':')
                append(it)
            }
            variant?.takeIf { it.isNotBlank() }?.let {
                append(':')
                append(it)
            }
        }

        fun dependencyCoordinateCandidates(group: String?, name: String, version: String?, variant: String? = null, unresolved: Boolean = false): List<String> {
            if (unresolved) {
                return listOf(canonicalDependencyCoordinate(group, name, null))
            }

            val coordinates = ArrayList<String>(2)
            if (!version.isNullOrBlank() && !variant.isNullOrBlank()) {
                coordinates.add(canonicalDependencyCoordinate(group, name, version, variant))
            }
            coordinates.add(canonicalDependencyCoordinate(group, name, version))
            return coordinates
        }

        data class TargetSourceSetSelection(
            val name: String,
            val isKotlin: Boolean
        )

        fun targetSourceSetSelection(targetSourceSetName: String?): TargetSourceSetSelection? {
            if (targetSourceSetName == null || targetSourceSetName == BUILDSCRIPT_SOURCE_SET) return null
            val isKotlin = targetSourceSetName.startsWith("kotlin:")
            val name = if (isKotlin) targetSourceSetName.substringAfter("kotlin:") else targetSourceSetName
            return TargetSourceSetSelection(name, isKotlin)
        }

        private fun noArgMethodResult(target: Any, name: String): Any? =
            target.javaClass.methods.find { it.name == name && it.parameterCount == 0 }?.invoke(target)

        private fun isResolveException(failure: Throwable): Boolean =
            generateSequence<Class<*>>(failure.javaClass) { it.superclass }.any { it.simpleName == "ResolveException" }

        /**
         * Gradle's reason for a failed configuration, as its console shows it under "What went wrong":
         * a `ResolveException`'s own message only names the configuration, so its causes stand in for it.
         * Nested causes follow as `>` lines, then the failure-specific hints Gradle prints under "Try:".
         */
        fun resolutionFailureReason(failure: Throwable): String {
            val lines = ArrayList<String>()
            val resolutions = LinkedHashSet<String>()
            val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())

            fun causesOf(throwable: Throwable): List<Throwable> {
                // Gradle's multi-cause exceptions hold every cause in `getCauses()`; `cause` is only the first.
                val causes = (noArgMethodResult(throwable, "getCauses") as? List<*>)?.filterIsInstance<Throwable>()
                return causes?.takeIf { it.isNotEmpty() } ?: listOfNotNull(throwable.cause)
            }

            fun addResolutions(throwable: Throwable) {
                (noArgMethodResult(throwable, "getResolutions") as? List<*>)?.forEach { resolution ->
                    resolution?.toString()?.takeIf { it.isNotBlank() }?.let(resolutions::add)
                }
            }

            fun add(throwable: Throwable, depth: Int, parentMessage: String?) {
                if (!seen.add(throwable)) return
                addResolutions(throwable)
                val message = throwable.message?.takeIf { it.isNotBlank() } ?: throwable.javaClass.name
                val childDepth = if (message == parentMessage) depth else {
                    val prefix = if (depth == 0) "" else "  ".repeat(depth - 1) + "> "
                    val continuation = " ".repeat(prefix.length)
                    message.trimEnd().lines().forEachIndexed { i, line -> lines.add((if (i == 0) prefix else continuation) + line) }
                    depth + 1
                }
                causesOf(throwable).forEach { add(it, childDepth, message) }
            }

            val topLevel = if (isResolveException(failure)) causesOf(failure).ifEmpty { listOf(failure) } else listOf(failure)
            if (topLevel.first() !== failure) {
                seen.add(failure)
                addResolutions(failure)
            }
            topLevel.forEach { add(it, 0, null) }
            resolutions.forEach { resolution ->
                resolution.trimEnd().lines().forEachIndexed { i, line -> lines.add((if (i == 0) "Try: " else "     ") + line) }
            }
            return lines.joinToString("\n")
        }

        /**
         * Encodes text that may hold newlines or `|` for one structured-line field, so the server can undo it exactly.
         * Only `%`, `|` and line breaks are encoded, so backslashes such as those in Windows paths pass through untouched.
         */
        fun encodeMultilineField(text: String): String = buildString {
            text.forEach {
                when (it) {
                    '%' -> append("%25")
                    '|' -> append("%7C")
                    '\n' -> append("%0A")
                    '\r' -> append("%0D")
                    else -> append(it)
                }
            }
        }
    }

    @get:Input
    abstract val checkUpdates: Property<Boolean>

    @get:Input
    abstract val onlyDirect: Property<Boolean>

    @get:Input
    abstract val downloadSources: Property<Boolean>

    @get:Input
    abstract val excludeBuildscript: Property<Boolean>

    @get:Input
    abstract val stableOnly: Property<Boolean>

    // Set for a run across the build, where a project the question doesn't fit is left out rather than failing the run.
    @get:Input
    abstract val skipUnmatchedProject: Property<Boolean>

    @get:Input
    @get:Optional
    abstract val versionFilter: Property<String>

    @get:Input
    @get:Optional
    abstract val targetConfig: Property<String>

    @get:Input
    @get:Optional
    abstract val targetSourceSet: Property<String>

    @get:Input
    @get:Optional
    abstract val dependencyFilter: Property<String>

    @get:Input
    abstract val projectPath: Property<String>

    @get:Input
    abstract val projectDisplayName: Property<String>

    @get:Input
    abstract val configurationsMetadata: MapProperty<String, McpConfigurationMetadata>

    @get:Input
    abstract val buildscriptConfigurationsMetadata: MapProperty<String, McpConfigurationMetadata>

    @get:Input
    abstract val configurationsGraphs: MapProperty<String, McpResolvedGraph>

    @get:Input
    abstract val buildscriptConfigurationsGraphs: MapProperty<String, McpResolvedGraph>

    // Inputs rather than printed while resolving, so a configuration-cache hit, which skips the providers, still reports them.
    @get:Input
    abstract val configurationFailures: MapProperty<String, String>

    @get:Input
    abstract val buildscriptConfigurationFailures: MapProperty<String, String>

    @get:Input
    abstract val latestVersions: MapProperty<String, String>

    @get:Input
    abstract val updateCheckFailures: MapProperty<String, String>

    @get:Input
    abstract val sourcesFiles: MapProperty<String, String>

    @get:Input
    abstract val repositories: ListProperty<McpRepositoryData>

    @get:Input
    abstract val buildscriptRepositories: ListProperty<McpRepositoryData>

    @get:Input
    abstract val sourceSets: MapProperty<String, McpSourceSetMetadata>

    @get:Input
    abstract val kotlinSourceSets: MapProperty<String, McpSourceSetMetadata>

    @get:Input
    @get:Optional
    abstract val jdkHome: Property<String>

    @get:Input
    @get:Optional
    abstract val jdkVersion: Property<String>

    init {
        group = "help"
        description = "Generates a structured dependency report for MCP."
        outputs.upToDateWhen { false }
    }

    fun extractConfigurationsMetadata(configs: Iterable<org.gradle.api.artifacts.Configuration>): Map<String, McpConfigurationMetadata> = buildMap {
        configs.forEach {
            val isInternal = it.name.endsWith(KMP_METADATA_CONFIGURATION_SUFFIX)
            val extendsFrom = ArrayList<String>()
            it.extendsFrom.forEach { extendsFrom.add(it.name) }
            val declaredDependencies = HashSet<Pair<String?, String>>()
            it.dependencies.forEach {
                if (it is org.gradle.api.artifacts.ProjectDependency) declaredDependencies.add("project" to projectDependencyPath(it))
                else declaredDependencies.add((it.group ?: "") to it.name)
            }

            put(
                it.name, McpConfigurationMetadata(
                    it.name, it.description, it.isCanBeResolved, extendsFrom,
                    declaredDependencies,
                    isInternal
                )
            )
        }
    }

    fun filterRelevantConfigs(
        configs: Iterable<org.gradle.api.artifacts.Configuration>,
        targetConfigName: String?,
        targetSourceSetConfigurationNames: Set<String>? = null
    ): List<org.gradle.api.artifacts.Configuration> {
        return configs.filter {
            it.isCanBeResolved &&
                    (targetConfigName == it.name || (targetConfigName == null && !it.name.endsWith(KMP_METADATA_CONFIGURATION_SUFFIX))) &&
                    (targetSourceSetConfigurationNames == null || it.name in targetSourceSetConfigurationNames)
        }
    }

    fun projectConfigurationsForScope(
        configs: Iterable<org.gradle.api.artifacts.Configuration>,
        targetConfigName: String?,
        targetSourceSetName: String?,
        targetSourceSetConfigurationNames: Set<String>? = null
    ): List<org.gradle.api.artifacts.Configuration> {
        if (targetSourceSetName == BUILDSCRIPT_SOURCE_SET || targetConfigName?.startsWith(BUILDSCRIPT_PREFIX) == true) {
            return emptyList()
        }
        return filterRelevantConfigs(configs, targetConfigName, targetSourceSetConfigurationNames)
    }

    fun buildscriptConfigurationsForScope(
        configs: Iterable<org.gradle.api.artifacts.Configuration>,
        targetConfigName: String?,
        targetSourceSetName: String?,
        excludeBuildscript: Boolean
    ): List<org.gradle.api.artifacts.Configuration> {
        if (targetSourceSetName != null && targetSourceSetName != BUILDSCRIPT_SOURCE_SET) return emptyList()
        if (targetConfigName != null && !targetConfigName.startsWith(BUILDSCRIPT_PREFIX)) return emptyList()

        val targetBuildscriptConfig = targetConfigName?.removePrefix(BUILDSCRIPT_PREFIX)
        if (targetBuildscriptConfig != null) {
            return configs.filter { it.name == targetBuildscriptConfig }
        }

        return if (!excludeBuildscript || targetSourceSetName == BUILDSCRIPT_SOURCE_SET) configs.toList() else emptyList()
    }

    data class ModuleDependencyInfo(
        val id: org.gradle.api.artifacts.component.ModuleComponentIdentifier,
        val coordinateCandidates: Set<String>
    ) {
        fun matchesRequestedScope(
            dependencyFilterRegex: Regex?,
            onlyDirect: Boolean,
            directDependencies: Set<String>
        ): Boolean {
            val selectedCoordinate = "${id.group}:${id.module}"
            val matchesDependency = dependencyFilterRegex == null ||
                    McpDependencyReportTask.matchesAnyDependencyCoordinate(dependencyFilterRegex, coordinateCandidates)
            val matchesDepth = !onlyDirect || selectedCoordinate in directDependencies
            return matchesDependency && matchesDepth
        }
    }

    data class DependencyInfo(
        val directDependencies: Set<String>,
        val allUniqueModuleComponents: Set<ModuleDependencyInfo>
    )

    fun resolveConfigurations(configs: List<org.gradle.api.artifacts.Configuration>, graphNamePrefix: String): McpConfigurationResolution {
        val graphs = HashMap<String, McpResolvedGraph>()
        val failures = HashMap<String, String>()
        configs.forEach {
            if (it.isCanBeResolved) {
                try {
                    val root = it.incoming.resolutionResult.root
                    val all = it.incoming.resolutionResult.allComponents
                    graphs[it.name] = McpGraphConverter.convertGraph("$graphNamePrefix${it.name}", root, all)
                } catch (e: Exception) {
                    failures[it.name] = resolutionFailureReason(e)
                }
            }
        }
        return McpConfigurationResolution(graphs, failures)
    }

    fun collectDependencyInfo(configs: List<org.gradle.api.artifacts.Configuration>, dependencyFilterRegex: Regex?): DependencyInfo {
        val directDependencies = mutableSetOf<String>()
        val moduleCandidates = linkedMapOf<org.gradle.api.artifacts.component.ModuleComponentIdentifier, MutableSet<String>>()

        configs.forEach { config ->
            config.dependencies.forEach {
                if (it is org.gradle.api.artifacts.ProjectDependency) {
                    directDependencies.add("project:${projectDependencyPath(it)}")
                } else if (it.group != null) {
                    directDependencies.add("${it.group}:${it.name}")
                }
            }
            try {
                config.incoming.resolutionResult.root.dependencies.forEach { dependency ->
                    val selected = (dependency as? org.gradle.api.artifacts.result.ResolvedDependencyResult)?.selected?.id
                    if (selected is org.gradle.api.artifacts.component.ModuleComponentIdentifier) {
                        directDependencies.add("${selected.group}:${selected.module}")
                    }
                }
                config.incoming.resolutionResult.allComponents.forEach { component ->
                    val id = component.id
                    if (id is org.gradle.api.artifacts.component.ModuleComponentIdentifier) {
                        val candidates = moduleCandidates.getOrPut(id) { linkedSetOf() }
                        if (dependencyFilterRegex != null) {
                            candidates.addAll(McpDependencyReportTask.dependencyCoordinateCandidates(id.group, id.module, id.version))
                            component.variants.forEach { variant ->
                                candidates.addAll(McpDependencyReportTask.dependencyCoordinateCandidates(id.group, id.module, id.version, variant.displayName))
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                println("[gradle-mcp] [ERROR] Failed to collect components from ${config.name}: ${e.message}")
            }
        }
        return DependencyInfo(directDependencies, moduleCandidates.map { ModuleDependencyInfo(it.key, it.value) }.toSet())
    }

    fun sourceSetConfigurationNames(
        targetSourceSetName: String?,
        sourceSetsData: Map<String, McpSourceSetMetadata>,
        kotlinSourceSetsData: Map<String, McpSourceSetMetadata>
    ): Set<String>? {
        val selection = targetSourceSetSelection(targetSourceSetName) ?: return null
        val metadata = when {
            selection.isKotlin -> kotlinSourceSetsData[selection.name]
            else -> sourceSetsData[selection.name] ?: kotlinSourceSetsData[selection.name]
        }
        return metadata?.configurations?.toSet()
    }

    fun collectTargetSourceSetConfigurationNames(proj: org.gradle.api.Project, targetSourceSetName: String?): Set<String>? {
        val selection = targetSourceSetSelection(targetSourceSetName) ?: return null
        val baseNames = linkedSetOf<String>()

        if (!selection.isKotlin) {
            val sourceSetsContainer = proj.extensions.findByType(SourceSetContainer::class.java)
            val sourceSet = sourceSetsContainer?.findByName(selection.name)
            if (sourceSet != null) {
                sourceSetConfigurationNamesFor(proj, sourceSet).forEach { baseNames.add(it) }
            }
        }

        if (baseNames.isEmpty()) {
            try {
                val kotlinExtension = proj.extensions.findByName("kotlin")
                if (kotlinExtension != null) {
                    val getSourceSets = kotlinExtension.javaClass.getMethod("getSourceSets")
                    val sourceSets = getSourceSets.invoke(kotlinExtension) as Iterable<*>
                    sourceSets.firstOrNull { ss ->
                        ss != null && ss.javaClass.getMethod("getName").invoke(ss) == selection.name
                    }?.let { ss ->
                        kotlinSourceSetConfigurationNamesFor(proj, ss).forEach { baseNames.add(it) }
                    }
                }
            } catch (e: Exception) {
                // Ignore. Validation in task execution reports unknown source sets with the serialized metadata.
            }
        }

        return baseNames
    }

    fun configurationNameOrNull(sourceSet: Any, propertyName: String): String? {
        return try {
            val methodName = "get" + propertyName.replaceFirstChar { it.uppercaseChar() }
            sourceSet.javaClass.getMethod(methodName).invoke(sourceSet) as? String
        } catch (e: Exception) {
            null
        }
    }

    fun extendsFromAny(
        config: org.gradle.api.artifacts.Configuration,
        targetNames: Set<String>,
        visited: MutableSet<String> = mutableSetOf()
    ): Boolean {
        if (!visited.add(config.name)) return false
        if (config.extendsFrom.any { it.name in targetNames }) return true
        return config.extendsFrom.any { extendsFromAny(it, targetNames, visited) }
    }

    fun sourceSetConfigurationNamesFor(proj: org.gradle.api.Project, sourceSet: org.gradle.api.tasks.SourceSet): Set<String> {
        val configs = linkedSetOf<String>()
        listOf(
            sourceSet.apiConfigurationName,
            sourceSet.implementationConfigurationName,
            sourceSet.compileOnlyConfigurationName,
            sourceSet.runtimeOnlyConfigurationName,
            sourceSet.annotationProcessorConfigurationName,
            sourceSet.compileClasspathConfigurationName,
            sourceSet.runtimeClasspathConfigurationName
        ).filter { proj.configurations.findByName(it) != null }.forEach { configs.add(it) }
        val declarationConfigs = configs.toSet()
        val sourceSetName = sourceSet.name
        val isMainSourceSet = sourceSetName.equals("main", ignoreCase = true)
        val isTestSourceSet = sourceSetName.equals("test", ignoreCase = true)
        proj.configurations
            .filter { it.name !in configs && it.name.contains(sourceSetName, ignoreCase = true) && extendsFromAny(it, declarationConfigs) }
            .filter {
                when {
                    isMainSourceSet -> !it.name.contains("Test", ignoreCase = true)
                    isTestSourceSet -> it.name.contains("Test", ignoreCase = true)
                    else -> true
                }
            }
            .forEach { configs.add(it.name) }
        return configs
    }

    fun kotlinSourceSetConfigurationNamesFor(proj: org.gradle.api.Project, sourceSet: Any): Set<String> {
        val configs = linkedSetOf<String>()
        val propNames = listOf("apiConfigurationName", "implementationConfigurationName", "compileOnlyConfigurationName", "runtimeOnlyConfigurationName")
        propNames.forEach {
            val configName = configurationNameOrNull(sourceSet, it)
            if (configName != null && proj.configurations.findByName(configName) != null) {
                configs.add(configName)
            }
        }
        val declarationConfigs = configs.toSet()
        val sourceSetName = sourceSet.javaClass.getMethod("getName").invoke(sourceSet) as String
        val capitalizedSourceSetName = sourceSetName.replaceFirstChar { it.uppercaseChar() }
        val isMainSourceSet = sourceSetName.endsWith("Main", ignoreCase = true)
        val isTestSourceSet = sourceSetName.endsWith("Test", ignoreCase = true)
        listOf(
            "kapt$capitalizedSourceSetName",
            "ksp$capitalizedSourceSetName",
            "${sourceSetName}AnnotationProcessor"
        ).forEach { configName ->
            if (proj.configurations.findByName(configName) != null) {
                configs.add(configName)
            }
        }
        proj.configurations
            .filter {
                !it.name.endsWith(KMP_METADATA_CONFIGURATION_SUFFIX) &&
                    (extendsFromAny(it, declarationConfigs) || it.name in configs)
            }
            .filter {
                when {
                    isMainSourceSet -> !it.name.contains("Test", ignoreCase = true)
                    isTestSourceSet -> it.name.contains("Test", ignoreCase = true) || it.name.contains(sourceSetName, ignoreCase = true)
                    else -> it.name.contains(sourceSetName, ignoreCase = true)
                }
            }
            .forEach { configs.add(it.name) }
        return configs
    }

    @TaskAction
    fun generate() {
        val mcpRenderer = McpDependencyReportRenderer()
        mcpRenderer.configurationsMetadata = configurationsMetadata.get()
        mcpRenderer.buildscriptConfigurationsMetadata = buildscriptConfigurationsMetadata.get()

        val checkUpdates = this.checkUpdates.get()
        val onlyDirect = this.onlyDirect.get()
        val targetConfig = this.targetConfig.orNull
        val targetSourceSet = this.targetSourceSet.orNull?.trim(' ', '"', '\'')
        val dependencyFilterValue = normalizeDependencyFilter(this.dependencyFilter.orNull)
        val dependencyFilterRegex = dependencyFilterValue?.let(::Regex)

        val projectPath = this.projectPath.get()
        val projectDisplayName = this.projectDisplayName.get()
        val projectMetadata: Map<String, McpConfigurationMetadata> = configurationsMetadata.get()
        val buildscriptMetadata: Map<String, McpConfigurationMetadata> = buildscriptConfigurationsMetadata.get()
        val sourceSetsData: Map<String, McpSourceSetMetadata> = sourceSets.get()
        val kotlinSourceSetsData: Map<String, McpSourceSetMetadata> = kotlinSourceSets.get()
        val targetSourceSetConfigNames = sourceSetConfigurationNames(targetSourceSet, sourceSetsData, kotlinSourceSetsData)

        // The server leaves a skipped project out of the report, and fails with these messages when it skipped every project.
        val skipUnmatched = skipUnmatchedProject.get()
        fun failOrSkip(message: String) {
            if (!skipUnmatched) throw IllegalArgumentException(message)
            mcpRenderer.outputSkipped(projectPath, message)
        }

        if (targetConfig != null) {
            val isBuildscript = targetConfig.startsWith(BUILDSCRIPT_PREFIX)
            val configName = if (isBuildscript) targetConfig.substringAfter(BUILDSCRIPT_PREFIX) else targetConfig
            val meta = if (isBuildscript) buildscriptMetadata else projectMetadata
            if (!meta.containsKey(configName)) {
                failOrSkip("Configuration '$targetConfig' not found in project '$projectPath'")
                return
            }
        }

        if (targetSourceSet != null && targetSourceSet != BUILDSCRIPT_SOURCE_SET) {
            if (targetSourceSetConfigNames == null) {
                failOrSkip("SourceSet '$targetSourceSet' not found in project '$projectPath'")
                return
            }
        }

        val projectConfigsToRender = projectMetadata.filter { (name, _) ->
            targetSourceSet != BUILDSCRIPT_SOURCE_SET &&
                    targetConfig?.startsWith(BUILDSCRIPT_PREFIX) != true &&
                    (targetConfig == null || targetConfig == name) &&
                    (targetSourceSetConfigNames == null || name in targetSourceSetConfigNames)
        }
        val buildscriptConfigsToRender: Map<String, McpConfigurationMetadata> = if (targetSourceSet == null || targetSourceSet == BUILDSCRIPT_SOURCE_SET) {
            buildscriptMetadata.filter { (name, _) ->
                when {
                    targetConfig == null -> !excludeBuildscript.get() || targetSourceSet == BUILDSCRIPT_SOURCE_SET
                    targetConfig.startsWith(BUILDSCRIPT_PREFIX) -> targetConfig == "${BUILDSCRIPT_PREFIX}$name"
                    else -> false
                }
            }
        } else emptyMap<String, McpConfigurationMetadata>()
        val allConfigs = projectConfigsToRender.keys + buildscriptConfigsToRender.keys.map { "${BUILDSCRIPT_PREFIX}$it" }

        var totalItems = allConfigs.size.toLong() * 2
        var completedItems = 0L

        fun reportProgress(category: String, detail: String) {
            completedItems++
            println("[gradle-mcp] [PROGRESS] [$category]: $completedItems/$totalItems: $detail")
        }

        fun updateTotal(newTotal: Long) {
            totalItems = newTotal
            println("[gradle-mcp] [PROGRESS] [Dependency Report]: TOTAL: $totalItems")
        }

        updateTotal(totalItems)

        val latestVersionsData: Map<String, String> = if (checkUpdates) latestVersions.get() else emptyMap()
        val sourcesFilesData: Map<String, String> = if (downloadSources.get()) sourcesFiles.get() else emptyMap()
        val projectRepositories = repositories.get()
        val buildscriptRepositoriesData = buildscriptRepositories.get()

        mcpRenderer.latestVersions = latestVersionsData
        mcpRenderer.sourcesFiles = sourcesFilesData
        mcpRenderer.checksEnabled = checkUpdates
        mcpRenderer.onlyDirect = onlyDirect
        mcpRenderer.dependencyFilterRegex = dependencyFilterRegex
        mcpRenderer.failedUpdateChecks = if (checkUpdates) updateCheckFailures.get().keys else emptySet()

        mcpRenderer.outputProject(projectPath, projectDisplayName)
        jdkHome.orNull?.takeIf { it.isNotBlank() }?.let {
            mcpRenderer.outputJdk(projectPath, it, jdkVersion.orNull?.takeIf { version -> version.isNotBlank() })
        }

        projectRepositories.forEach {
            mcpRenderer.outputRepository(projectPath, it.name, it.url)
        }
        buildscriptRepositoriesData.forEach {
            mcpRenderer.outputRepository(projectPath, "${BUILDSCRIPT_PREFIX}${it.name}", it.url)
        }
        if (checkUpdates) {
            updateCheckFailures.get().forEach { (module, reason) ->
                mcpRenderer.outputUpdateCheckFailure(projectPath, module, reason)
            }
        }

        val emittedSourceSets = linkedMapOf<String, McpSourceSetMetadata>()
        fun addSourceSetMetadata(name: String, metadata: McpSourceSetMetadata) {
            val existing = emittedSourceSets[name]
            emittedSourceSets[name] = if (existing == null) {
                metadata
            } else {
                McpSourceSetMetadata(
                    ArrayList((existing.configurations + metadata.configurations).distinct()),
                    existing.isJvm || metadata.isJvm
                )
            }
        }
        sourceSetsData.forEach { (name, metadata) -> addSourceSetMetadata(name, metadata) }
        val shouldOutputBuildscriptSourceSet = (targetSourceSet == null && !excludeBuildscript.get()) ||
                targetSourceSet == BUILDSCRIPT_SOURCE_SET ||
                targetConfig?.startsWith(BUILDSCRIPT_PREFIX) == true
        if (shouldOutputBuildscriptSourceSet) {
            addSourceSetMetadata(BUILDSCRIPT_SOURCE_SET, McpSourceSetMetadata(ArrayList(buildscriptMetadata.keys.map { "${BUILDSCRIPT_PREFIX}$it" }), true))
        }
        kotlinSourceSetsData.forEach { (name, metadata) -> addSourceSetMetadata("kotlin:$name", metadata) }
        emittedSourceSets.forEach { (name, metadata) ->
            mcpRenderer.outputSourceSet(projectPath, name, metadata.configurations, metadata.isJvm)
        }

        mcpRenderer.startProject(projectPath, projectDisplayName)

        // Failed configurations in scope, by the name the report shows, in the order they're rendered.
        val unresolvedConfigs = linkedMapOf<String, String>()

        val graphs: Map<String, McpResolvedGraph> = configurationsGraphs.get()
        val failures: Map<String, String> = configurationFailures.get()
        for (entry in projectConfigsToRender.entries) {
            val name = entry.key
            val metadata = entry.value
            reportProgress("Resolving", name)
            reportProgress("Collecting", "[$projectPath] $name")
            val failure = failures[name]
            if (failure != null) unresolvedConfigs[name] = failure
            mcpRenderer.startConfiguration(projectPath, name, metadata, failure)
            val graph = graphs[name]
            if (graph != null) {
                mcpRenderer.render(projectPath, graph, name)
            } else if (!metadata.isCanBeResolved) {
                mcpRenderer.renderUnresolvable(projectPath, name, metadata)
            }
            mcpRenderer.completeConfiguration()
        }

        mcpRenderer.inBuildscript = true
        val bGraphs: Map<String, McpResolvedGraph> = buildscriptConfigurationsGraphs.get()
        val bFailures: Map<String, String> = buildscriptConfigurationFailures.get()
        for (entry in buildscriptConfigsToRender.entries) {
            val name = entry.key
            val metadata = entry.value
            val fullName = "${BUILDSCRIPT_PREFIX}$name"
            reportProgress("Resolving", fullName)
            reportProgress("Collecting", "[$projectPath] $fullName")
            val failure = bFailures[name]
            if (failure != null) unresolvedConfigs[fullName] = failure
            mcpRenderer.startConfiguration(projectPath, name, metadata, failure)
            val graph = bGraphs[name]
            if (graph != null) {
                mcpRenderer.render(projectPath, graph, fullName)
            } else if (!metadata.isCanBeResolved) {
                mcpRenderer.renderUnresolvable(projectPath, name, metadata)
            }
            mcpRenderer.completeConfiguration()
        }
        mcpRenderer.inBuildscript = false
        mcpRenderer.completeProject()

        val scopeDescription = when {
            targetConfig != null -> "configuration '$targetConfig' in project '$projectPath'"
            targetSourceSet != null -> "source set '$targetSourceSet' in project '$projectPath'"
            else -> "project '$projectPath'"
        }

        if (dependencyFilterRegex != null && mcpRenderer.filterableDependencyCount == 0) {
            // The report beside this note shows each reason, so the note only names what wasn't searched.
            val note = if (unresolvedConfigs.isEmpty()) {
                "Dependency filter '$dependencyFilterValue' was applied, but $scopeDescription contains no dependency candidates."
            } else {
                "Dependency filter '$dependencyFilterValue' was applied, but the configurations searched in $scopeDescription contain no dependency candidates. " +
                        "Not searched, because they couldn't be resolved: ${unresolvedConfigs.keys.joinToString(", ")}."
            }
            if (skipUnmatched) mcpRenderer.outputSkipped(projectPath, note) else mcpRenderer.outputNote(projectPath, note)
        }

        if (dependencyFilterRegex != null && mcpRenderer.filterableDependencyCount > 0 && mcpRenderer.emittedDependencyCount == 0) {
            // This error discards the report, so it carries the reasons itself.
            val message = buildString {
                if (onlyDirect) {
                    append("Dependency filter '$dependencyFilterValue' matched none of the direct dependencies in $scopeDescription. Set `onlyDirect` to false to search the full tree.")
                } else {
                    append("Dependency filter '$dependencyFilterValue' matched zero dependencies in $scopeDescription.")
                }
                if (unresolvedConfigs.isNotEmpty()) {
                    append(" These configurations couldn't be resolved, so they weren't searched:")
                    unresolvedConfigs.forEach { (name, reason) ->
                        reason.lines().forEachIndexed { i, line -> append(if (i == 0) "\n- $name: $line" else "\n  $line") }
                    }
                }
            }
            failOrSkip(message)
        }
    }
}

class McpDependencyReportRenderer {
    var latestVersions: Map<String, String> = emptyMap()
    var sourcesFiles: Map<String, String> = emptyMap()
    var failedUpdateChecks: Set<String> = emptySet()
    var checksEnabled: Boolean = false
    var onlyDirect: Boolean = false
    var dependencyFilterRegex: Regex? = null
    var inBuildscript: Boolean = false
    var configurationsMetadata: Map<String, McpConfigurationMetadata> = emptyMap()
    var buildscriptConfigurationsMetadata: Map<String, McpConfigurationMetadata> = emptyMap()
    var filterableDependencyCount: Int = 0
    var emittedDependencyCount: Int = 0

    // Visit keys of the dependencies a filter match sits under, in the graph being rendered. A filtered
    // report keeps them so the depth markers describe real edges: the parser nests each line under the
    // last shallower one, and consumers are inverted from that nesting.
    private var ancestorsOfMatches: Set<String> = emptySet()
    private val hierarchyCache = mutableMapOf<String, List<String>>()
    private val declaringConfigCache = mutableMapOf<Pair<String, String>, String?>()

    private fun String.escape() = replace("|", "\\|")

    fun outputProject(path: String, displayName: String) {
        println("[gradle-mcp] [DEPENDENCIES] PROJECT | ${path.escape()} | ${displayName.escape()}")
    }

    fun outputRepository(path: String, name: String, url: String) {
        println("[gradle-mcp] [DEPENDENCIES] REPOSITORY | ${path.escape()} | ${name.escape()} | ${url.escape()}")
    }

    fun outputSourceSet(path: String, name: String, configurations: List<String>, isJvm: Boolean) {
        println("[gradle-mcp] [DEPENDENCIES] SOURCESET | ${path.escape()} | ${name.escape()} | ${configurations.joinToString(",").escape()} | $isJvm")
    }

    fun outputJdk(path: String, jdkHome: String, version: String?) {
        println("[gradle-mcp] [DEPENDENCIES] JDK | ${path.escape()} | ${jdkHome.escape()} | ${(version ?: "").escape()}")
    }

    fun outputUpdateCheckFailure(path: String, module: String, reason: String) {
        println("[gradle-mcp] [DEPENDENCIES] UPDATE_CHECK_FAILURE | ${path.escape()} | ${module.escape()} | ${McpDependencyReportTask.encodeMultilineField(reason)}")
    }

    fun outputNote(path: String, message: String) {
        println("[gradle-mcp] [DEPENDENCIES] NOTE | ${path.escape()} | ${message.escape()}")
    }

    fun outputSkipped(path: String, message: String) {
        println("[gradle-mcp] [DEPENDENCIES] SKIPPED | ${path.escape()} | ${McpDependencyReportTask.encodeMultilineField(message)}")
    }

    fun startProject(path: String, displayName: String) {}

    fun completeProject() {}

    fun startConfiguration(projectPath: String, name: String, metadata: McpConfigurationMetadata, failure: String? = null) {
        val prefix = if (inBuildscript) McpDependencyReportTask.BUILDSCRIPT_PREFIX else ""
        val extendsFrom = metadata.extendsFrom.map { if (inBuildscript) "${McpDependencyReportTask.BUILDSCRIPT_PREFIX}$it" else it }.joinToString(",")
        // The failure goes last: it keeps its backslashes, so one at its end would hide a separator after it.
        println("[gradle-mcp] [DEPENDENCIES] CONFIGURATION | ${projectPath.escape()} | $prefix${name.escape()} | ${metadata.isCanBeResolved} | ${extendsFrom.escape()} | ${metadata.description?.escape() ?: ""} | ${metadata.isInternal} | ${McpDependencyReportTask.encodeMultilineField(failure ?: "")}")
    }

    fun render(projectPath: String, graph: McpResolvedGraph, configName: String) {
        val root = graph.components[graph.rootId] ?: return
        val visited = mutableSetOf<String>()
        val rootVariant = graph.rootVariantName?.let { root.variants[it] } ?: root.variants.values.firstOrNull()
        visited.add(visitKey(root, rootVariant))
        ancestorsOfMatches = dependencyFilterRegex?.takeUnless { onlyDirect }?.let { findAncestorsOfMatches(graph, it) } ?: emptySet()
        graph.rootDependencies.forEach {
            val declaringName = findDeclaringConfiguration(configName, it.requested)
            val fullName = if (declaringName != null && inBuildscript && !declaringName.startsWith(McpDependencyReportTask.BUILDSCRIPT_PREFIX)) {
                "${McpDependencyReportTask.BUILDSCRIPT_PREFIX}$declaringName"
            } else declaringName
            if (declaringName == configName || (declaringName == null && !inBuildscript)) {
                renderDependency(projectPath, graph, it, 1, visited, null)
            } else {
                renderDependency(projectPath, graph, it, 1, visited, fullName)
            }
        }
    }

    fun renderUnresolvable(projectPath: String, configName: String, metadata: McpConfigurationMetadata) {
        metadata.declaredDependencies.forEach { (group, name) ->
            val filter = dependencyFilterRegex
            filterableDependencyCount++
            val coordinates = if (filter == null) emptyList() else McpDependencyReportTask.dependencyCoordinateCandidates(group, name, null, unresolved = true)
            if (filter != null && !McpDependencyReportTask.matchesAnyDependencyCoordinate(filter, coordinates)) return@forEach
            emittedDependencyCount++
            val markers = "*"
            val requested = if (group == "project") "project $name" else if (group != null) "$group:$name" else name
            val updatesChecked = isUpdateCheckComplete(group ?: "", name)
            println("[gradle-mcp] [DEPENDENCIES] DEP | ${projectPath.escape()} | $markers | UNRESOLVED:${requested.escape()} | ${(group ?: "").escape()} | ${name.escape()} | | UNRESOLVABLE CONFIGURATION | | true | | | | | $updatesChecked")
        }
    }

    private fun findDeclaringConfiguration(currentConfigName: String, requested: String): String? {
        val key = currentConfigName to requested
        return declaringConfigCache.getOrPut(key) {
            val metadataMap = if (inBuildscript) buildscriptConfigurationsMetadata else configurationsMetadata
            val unprefixedCurrent = currentConfigName.removePrefix(McpDependencyReportTask.BUILDSCRIPT_PREFIX)
            val hierarchy = hierarchyCache.getOrPut(currentConfigName) {
                val result = mutableListOf<String>()
                fun collect(name: String) {
                    if (name in result) return
                    result.add(name)
                    metadataMap[name]?.extendsFrom?.forEach { collect(it) }
                }
                collect(unprefixedCurrent)
                result
            }
            for (confName in hierarchy) {
                val metadata = metadataMap[confName] ?: continue
                val declaredDeps = metadata.declaredDependencies
                val match = declaredDeps.any { (group, name) ->
                    if (group == "project") {
                        val reqPath = requested.substringAfter("project ").trim()
                        val declPath = name.trim()
                        declPath == reqPath || (declPath == ":" && reqPath == ":") || declPath == reqPath.removePrefix(":") || (declPath.startsWith(":") && declPath.removePrefix(":") == reqPath)
                    } else if (group != null && group.isNotEmpty()) {
                        requested.startsWith("$group:$name")
                    } else {
                        requested.startsWith(name)
                    }
                }
                if (match) return@getOrPut if (inBuildscript) "${McpDependencyReportTask.BUILDSCRIPT_PREFIX}$confName" else confName
            }
            null
        }
    }

    private fun selectedNode(graph: McpResolvedGraph, dep: McpResolvedDependency): Pair<McpResolvedComponent, McpResolvedVariant?>? {
        val selected = dep.selectedId?.let { graph.components[it] } ?: return null
        return selected to (dep.variantName?.let { selected.variants[it] } ?: selected.variants.values.firstOrNull())
    }

    private fun visitKey(component: McpResolvedComponent, variant: McpResolvedVariant?): String =
        if (variant != null) "${component.id} | ${variant.name} | ${variant.capabilities.joinToString(",")}" else component.id

    private fun selectedMatches(filter: Regex, selected: McpResolvedComponent, variant: McpResolvedVariant?): Boolean =
        McpDependencyReportTask.matchesAnyDependencyCoordinate(
            filter,
            McpDependencyReportTask.dependencyCoordinateCandidates(selected.group, selected.name, selected.version, variant?.name)
        )

    private fun unresolvedMatches(filter: Regex, requested: String): Boolean {
        val parts = requested.split(":")
        val group = if (parts.size >= 2) parts[0] else null
        val name = if (parts.size >= 2) parts[1] else parts[0]
        return McpDependencyReportTask.matchesAnyDependencyCoordinate(filter, McpDependencyReportTask.dependencyCoordinateCandidates(group, name, null, unresolved = true))
    }

    private fun findAncestorsOfMatches(graph: McpResolvedGraph, filter: Regex): Set<String> {
        val parentsByChild = HashMap<String, MutableList<String>>()
        val found = HashSet<String>()
        val queue = ArrayDeque<String>()
        fun reach(key: String) {
            if (found.add(key)) queue.addLast(key)
        }
        graph.components.values.forEach { component ->
            component.variants.values.forEach { variant ->
                val parentKey = visitKey(component, variant)
                variant.dependencies.forEach { dep ->
                    val child = selectedNode(graph, dep)
                    if (child == null) {
                        if (dep.selectedId == null && unresolvedMatches(filter, dep.requested)) reach(parentKey)
                    } else {
                        if (selectedMatches(filter, child.first, child.second)) reach(parentKey)
                        parentsByChild.getOrPut(visitKey(child.first, child.second)) { mutableListOf() }.add(parentKey)
                    }
                }
            }
        }
        while (queue.isNotEmpty()) parentsByChild[queue.removeFirst()]?.forEach(::reach)
        return found
    }

    private fun renderDependency(projectPath: String, graph: McpResolvedGraph, dep: McpResolvedDependency, depth: Int, visited: MutableSet<String>, fromConfiguration: String?) {
        val markers = "*".repeat(depth)
        if (dep.selectedId != null) {
            val (selected, variant) = selectedNode(graph, dep) ?: return
            if (onlyDirect && depth > 1) return
            val visitKey = visitKey(selected, variant)
            val alreadyVisited = !visited.add(visitKey)
            filterableDependencyCount++
            val filter = dependencyFilterRegex
            val coordinateMatches = filter == null || selectedMatches(filter, selected, variant)
            if (!coordinateMatches && visitKey !in ancestorsOfMatches) return
            if (coordinateMatches) emittedDependencyCount++

            val latestVersion = latestVersions["${selected.group}:${selected.name}"] ?: ""
            val sourcesFile = sourcesFiles[selected.id] ?: ""
            val updatesChecked = isUpdateCheckComplete(selected.group, selected.name)
            val reason = selected.selectionReason.let { if (it.startsWith("requested: ")) it.removePrefix("requested: ") else it }
            if (variant != null) {
                println("[gradle-mcp] [DEPENDENCIES] DEP | ${projectPath.escape()} | $markers | ${selected.id.escape()} | ${selected.group.escape()} | ${selected.name.escape()} | ${selected.version.escape()} | ${McpDependencyReportTask.encodeMultilineField(reason)} | ${latestVersion.escape()} | ${depth == 1} | ${variant.name.escape()} | ${variant.capabilities.joinToString(",").escape()} | ${(fromConfiguration ?: "").escape()} | ${sourcesFile.escape()} | $updatesChecked | ${(selected.commonComponentId ?: "").escape()}")
                if (!alreadyVisited) variant.dependencies.forEach { renderDependency(projectPath, graph, it, depth + 1, visited, null) }
            } else {
                println("[gradle-mcp] [DEPENDENCIES] DEP | ${projectPath.escape()} | $markers | ${selected.id.escape()} | ${selected.group.escape()} | ${selected.name.escape()} | ${selected.version.escape()} | ${McpDependencyReportTask.encodeMultilineField(reason)} | ${latestVersion.escape()} | ${depth == 1} | | | ${(fromConfiguration ?: "").escape()} | ${sourcesFile.escape()} | $updatesChecked | ${(selected.commonComponentId ?: "").escape()}")
            }
        } else {
            if (onlyDirect && depth > 1) return
            val requested = dep.requested
            val parts = requested.split(":")
            val group = if (parts.size >= 2) parts[0] else null
            val name = if (parts.size >= 2) parts[1] else parts[0]
            val version = if (parts.size >= 3) parts[2] else ""
            filterableDependencyCount++
            val filter = dependencyFilterRegex
            if (filter != null && !unresolvedMatches(filter, requested)) return
            emittedDependencyCount++
            val updatesChecked = isUpdateCheckComplete(group ?: "", name)
            println("[gradle-mcp] [DEPENDENCIES] DEP | ${projectPath.escape()} | $markers | UNRESOLVED:${requested.escape()} | ${(group ?: "").escape()} | ${name.escape()} | ${version.escape()} | ${McpDependencyReportTask.encodeMultilineField(dep.failure ?: "unknown")} | | ${depth == 1} | | | ${(fromConfiguration ?: "").escape()} | | $updatesChecked |")
        }
    }

    /** With checks on, false only when the module's update check ran and failed, so an entry the check never covered isn't marked skipped. */
    private fun isUpdateCheckComplete(group: String, name: String): Boolean {
        if (!checksEnabled) return false
        return "$group:$name" !in failedUpdateChecks
    }

    fun completeConfiguration() {}

    fun complete() {}
}

class McpGraphConverter(
    private val components: HashMap<String, McpResolvedComponent>,
    private val commonIdByPlatformId: Map<String, String>
) {
    companion object {
        fun convertGraph(configName: String, root: org.gradle.api.artifacts.result.ResolvedComponentResult, allComponents: Set<org.gradle.api.artifacts.result.ResolvedComponentResult>): McpResolvedGraph {
            val commonIdByPlatformId = buildMap {
                allComponents.forEach { comp ->
                    comp.variants.forEach { variant ->
                        // Variant points to platform artifact via "available-at" metadata
                        val external = (variant as? org.gradle.api.artifacts.result.ResolvedVariantResult)?.externalVariant?.orElse(null)
                        if (external != null) {
                            put(external.owner.toString(), comp.id.toString())
                        }
                    }
                }
            }

            val components = HashMap<String, McpResolvedComponent>()
            val converter = McpGraphConverter(components, commonIdByPlatformId)
            val rootId = converter.convert(root)
            val rootDependencies = ArrayList<McpResolvedDependency>()
            val seen = mutableSetOf<String>()
            root.dependencies.forEach {
                val requested = it.requested.toString()
                val variant = (it as? org.gradle.api.artifacts.result.ResolvedDependencyResult)?.resolvedVariant
                val key = "$requested | ${variant?.displayName}"
                if (!seen.add(key)) return@forEach

                if (it is org.gradle.api.artifacts.result.ResolvedDependencyResult) {
                    rootDependencies.add(McpResolvedDependency(requested, converter.convert(it.selected), variant?.displayName, null))
                } else if (it is org.gradle.api.artifacts.result.UnresolvedDependencyResult) {
                    rootDependencies.add(McpResolvedDependency(requested, null, null, McpDependencyReportTask.resolutionFailureReason(it.failure)))
                } else {
                    rootDependencies.add(McpResolvedDependency(requested, null, null, "unknown dependency type"))
                }
            }

            return McpResolvedGraph(rootId, null, rootDependencies, components)
        }
    }

    private fun convert(component: org.gradle.api.artifacts.result.ResolvedComponentResult): String {
        val id = component.id.toString()
        if (id in components) return id

        val (group, name, version) = when (val cid = component.id) {
            is org.gradle.api.artifacts.component.ModuleComponentIdentifier -> Triple(cid.group, cid.module, cid.version)
            is org.gradle.api.artifacts.component.ProjectComponentIdentifier -> Triple("project", cid.projectPath, "")
            else -> Triple("", component.id.displayName, "")
        }

        // Register placeholder to break infinite recursion
        val mcpVariants = HashMap<String, McpResolvedVariant>()
        val mcpComp = McpResolvedComponent(id, group, name, version, component.selectionReason.toString(), mcpVariants, commonIdByPlatformId[id])
        components[id] = mcpComp

        component.variants.forEach {
            val depsList = component.getDependenciesForVariant(it)

            val deps = ArrayList<McpResolvedDependency>()
            depsList.forEach {
                val requested = it.requested.toString()
                if (it is org.gradle.api.artifacts.result.ResolvedDependencyResult) {
                    deps.add(McpResolvedDependency(requested, convert(it.selected), it.resolvedVariant.displayName, null))
                } else if (it is org.gradle.api.artifacts.result.UnresolvedDependencyResult) {
                    deps.add(McpResolvedDependency(requested, null, null, McpDependencyReportTask.resolutionFailureReason(it.failure)))
                } else {
                    deps.add(McpResolvedDependency(requested, null, null, "unknown dependency type"))
                }
            }
            val capabilities = ArrayList<String>()
            it.capabilities.forEach { capabilities.add("${it.group}:${it.name}:${it.version}") }
            mcpVariants[it.displayName] = McpResolvedVariant(it.displayName, capabilities, deps)
        }

        return id
    }
}

object McpJvmMetadataHelpers {
fun mcpNoArgMethod(target: Any, name: String) =
    target.javaClass.methods.find { it.name == name && it.parameterCount == 0 }

fun mcpReflectName(target: Any): String? =
    mcpNoArgMethod(target, "getName")?.invoke(target) as? String

fun mcpCollectSourceSetConfigurationNames(proj: org.gradle.api.Project, sourceSet: Any): ArrayList<String> {
    val configs = ArrayList<String>()
    listOf(
        "apiConfigurationName",
        "implementationConfigurationName",
        "compileOnlyConfigurationName",
        "runtimeOnlyConfigurationName",
        "compileClasspathConfigurationName",
        "runtimeClasspathConfigurationName",
        "annotationProcessorConfigurationName"
    ).forEach { propertyName ->
        try {
            val methodName = "get" + propertyName.replaceFirstChar { it.uppercaseChar() }
            val configName = mcpNoArgMethod(sourceSet, methodName)?.invoke(sourceSet) as? String
            if (configName != null && proj.configurations.findByName(configName) != null) {
                configs.add(configName)
            }
        } catch (e: Exception) {
            proj.logger.debug("Could not inspect source-set configuration property $propertyName for ${proj.path}.", e)
        }
    }
    return configs
}

fun mcpAttributeValueName(value: Any?): String =
    when (value) {
        null -> ""
        else -> mcpReflectName(value) ?: value.toString()
    }

fun mcpConfigurationAttributesIndicateJvm(proj: org.gradle.api.Project, configName: String): Boolean {
    val config = proj.configurations.findByName(configName) ?: return false
    return config.attributes.keySet().any { attribute ->
        @Suppress("UNCHECKED_CAST")
        val typedAttribute = attribute as org.gradle.api.attributes.Attribute<Any>
        val valueName = mcpAttributeValueName(config.attributes.getAttribute(typedAttribute))
        when (attribute.name) {
            "org.jetbrains.kotlin.platform.type" -> valueName.equals("jvm", ignoreCase = true)
            "org.gradle.jvm.environment" -> true
            "org.gradle.usage" -> valueName in setOf("java-api", "java-runtime")
            else -> false
        }
    }
}

fun mcpConfigurationsIndicateJvm(proj: org.gradle.api.Project, configs: Iterable<String>): Boolean =
    configs.any { mcpConfigurationAttributesIndicateJvm(proj, it) }

fun mcpCollectJavaSourceSetMetadata(proj: org.gradle.api.Project): Map<String, McpSourceSetMetadata> {
    val sourceSetsContainer = proj.extensions.findByType(SourceSetContainer::class.java) ?: return emptyMap()
    return sourceSetsContainer.associate { ss ->
        val configs = mcpCollectSourceSetConfigurationNames(proj, ss)
        ss.name to McpSourceSetMetadata(configs, true)
    }
}

fun mcpKotlinTargetIsJvm(target: Any): Boolean {
    val platformType = mcpNoArgMethod(target, "getPlatformType")?.invoke(target)
    val platformName = mcpAttributeValueName(platformType)
    return platformName.equals("jvm", ignoreCase = true)
}

fun mcpAddKotlinSourceSetName(value: Any?, result: MutableSet<String>) {
    when (value) {
        null -> return
        is Iterable<*> -> value.forEach { if (it != null) mcpReflectName(it)?.let(result::add) }
        else -> mcpReflectName(value)?.let(result::add)
    }
}

fun mcpCollectJvmKotlinSourceSetNames(proj: org.gradle.api.Project, kotlinExtension: Any): Set<String> {
    return try {
        val targets = buildList {
            val targetCollection = mcpNoArgMethod(kotlinExtension, "getTargets")?.invoke(kotlinExtension)
            if (targetCollection is Iterable<*>) {
                targetCollection.filterNotNull().forEach(::add)
            }
            mcpNoArgMethod(kotlinExtension, "getTarget")?.invoke(kotlinExtension)?.let(::add)
        }
        buildSet {
            targets.filterNotNull().filter(::mcpKotlinTargetIsJvm).forEach { target ->
                val compilations = mcpNoArgMethod(target, "getCompilations")?.invoke(target) as? Iterable<*> ?: emptyList<Any>()
                compilations.filterNotNull().forEach { compilation ->
                    mcpAddKotlinSourceSetName(mcpNoArgMethod(compilation, "getKotlinSourceSets")?.invoke(compilation), this)
                    mcpAddKotlinSourceSetName(mcpNoArgMethod(compilation, "getDefaultSourceSet")?.invoke(compilation), this)
                }
            }
        }
    } catch (e: Exception) {
        proj.logger.warn("Failed to inspect Kotlin JVM target source sets for JDK source detection; marking Kotlin source sets as non-JVM.")
        proj.logger.debug("Kotlin JVM target source set inspection failed.", e)
        emptySet()
    }
}

fun mcpCollectKotlinSourceSetMetadata(proj: org.gradle.api.Project): Map<String, McpSourceSetMetadata> {
    val kotlinExtension = proj.extensions.findByName("kotlin") ?: return emptyMap()
    val jvmSourceSetNames = mcpCollectJvmKotlinSourceSetNames(proj, kotlinExtension)

    return try {
        val getSourceSets = mcpNoArgMethod(kotlinExtension, "getSourceSets")
        if (getSourceSets == null) {
            proj.logger.warn("Kotlin plugin detected for ${proj.path}, but getSourceSets was not found; marking Kotlin source sets as non-JVM")
            return emptyMap()
        }
        val sourceSets = getSourceSets.invoke(kotlinExtension) as? NamedDomainObjectContainer<*> ?: return emptyMap()
        sourceSets.filterNotNull().associate { ss ->
            val ssName = mcpReflectName(ss) ?: ""
            val configs = mcpCollectSourceSetConfigurationNames(proj, ss)
            val isJvm = ssName in jvmSourceSetNames ||
                    mcpConfigurationsIndicateJvm(proj, configs) ||
                    (proj.plugins.hasPlugin("org.jetbrains.kotlin.jvm") && ssName in setOf("main", "test"))
            ssName to McpSourceSetMetadata(configs, isJvm)
        }
    } catch (e: Exception) {
        proj.logger.warn("Failed to inspect Kotlin source sets for JDK source detection; marking Kotlin source sets as non-JVM.")
        proj.logger.debug("Kotlin source set inspection failed.", e)
        emptyMap()
    }
}

fun mcpHasJvmSourceSets(
    proj: org.gradle.api.Project,
    javaSourceSets: Map<String, McpSourceSetMetadata>,
    kotlinSourceSets: Map<String, McpSourceSetMetadata>
): Boolean =
    javaSourceSets.values.any { it.isJvm } ||
            kotlinSourceSets.values.any { it.isJvm } ||
            proj.buildscript.configurations.findByName("classpath") != null

fun mcpDetectJdk(
    proj: org.gradle.api.Project,
    javaSourceSets: Map<String, McpSourceSetMetadata>,
    kotlinSourceSets: Map<String, McpSourceSetMetadata>
): Pair<String, String?>? {
    if (!mcpHasJvmSourceSets(proj, javaSourceSets, kotlinSourceSets)) return null

    try {
        val javaExt = proj.extensions.findByType(org.gradle.api.plugins.JavaPluginExtension::class.java)
        if (javaExt != null && (
                    javaExt.toolchain.languageVersion.isPresent ||
                            javaExt.toolchain.vendor.isPresent ||
                            javaExt.toolchain.implementation.isPresent
                    )
        ) {
            val service = proj.extensions.getByType(org.gradle.jvm.toolchain.JavaToolchainService::class.java)
            val launcher = service.launcherFor(javaExt.toolchain).get()
            val metadata = launcher.metadata
            return metadata.installationPath.asFile.absolutePath to metadata.languageVersion.asInt().toString()
        }
    } catch (e: Exception) {
        proj.logger.warn("Java toolchain JDK detection failed for ${proj.path}; falling back to Kotlin toolchain or daemon JDK.")
        proj.logger.debug("Java toolchain JDK detection failed for ${proj.path}.", e)
    }

    try {
        val kotlinExt = proj.extensions.findByName("kotlin")
        if (kotlinExt != null) {
            val jvmToolchainMethod = mcpNoArgMethod(kotlinExt, "getJvmToolchain")
            if (jvmToolchainMethod == null) {
                proj.logger.warn("Kotlin plugin detected for ${proj.path}, but getJvmToolchain was not found; falling back to daemon JDK.")
            }
            val jvmToolchain = jvmToolchainMethod?.invoke(kotlinExt)
            val languageVersionMethod = jvmToolchain?.let { mcpNoArgMethod(it, "getLanguageVersion") }
            if (jvmToolchain != null && languageVersionMethod == null) {
                proj.logger.warn("Kotlin JVM toolchain detected for ${proj.path}, but getLanguageVersion was not found; falling back to daemon JDK.")
            }
            val versionStr = languageVersionMethod?.invoke(jvmToolchain)?.toString()
            val version = versionStr?.let { Regex("\\d+").find(it)?.value?.toIntOrNull() }
            if (version != null) {
                val service = proj.extensions.getByType(org.gradle.jvm.toolchain.JavaToolchainService::class.java)
                val spec = proj.objects.newInstance(org.gradle.jvm.toolchain.JavaToolchainSpec::class.java)
                spec.languageVersion.set(org.gradle.jvm.toolchain.JavaLanguageVersion.of(version))
                val metadata = service.launcherFor(spec).get().metadata
                return metadata.installationPath.asFile.absolutePath to metadata.languageVersion.asInt().toString()
            }
        }
    } catch (e: Exception) {
        proj.logger.warn("Kotlin toolchain JDK detection failed for ${proj.path}; falling back to daemon JDK.")
        proj.logger.debug("Kotlin toolchain JDK detection failed for ${proj.path}.", e)
    }

    return try {
        val current = org.gradle.internal.jvm.Jvm.current()
        current.javaHome.absolutePath to current.javaVersion?.toString()
    } catch (e: Exception) {
        proj.logger.warn("Daemon JDK detection failed for ${proj.path}.")
        proj.logger.debug("Daemon JDK detection failed for ${proj.path}.", e)
        null
    }
}
}

gradle.lifecycle.beforeProject {
    tasks.register("mcpDependencyReport", McpDependencyReportTask::class.java) {
        val proj = this.project

        fun mcpProp(name: String): String? = if (proj.hasProperty("mcp.$name")) proj.property("mcp.$name").toString() else System.getProperty("mcp.$name")

        val checkUpdatesBool = mcpProp("checkUpdates") == "true"
        val onlyDirectBool = mcpProp("onlyDirect") == "true"
        val downloadSourcesBool = mcpProp("downloadSources") == "true"
        val excludeBuildscriptBool = mcpProp("excludeBuildscript") == "true"
        val stableOnlyBool = mcpProp("stableOnly") == "true"
        val versionFilterValue = mcpProp("versionFilter")
        val targetConfigName = mcpProp("configuration")
        val targetSourceSetName = mcpProp("sourceSet")?.trim(' ', '"', '\'')
        val dependencyFilterValue = McpDependencyReportTask.normalizeDependencyFilter(mcpProp("dependencyFilter"))
        val dependencyFilterRegex = dependencyFilterValue?.let(::Regex)

        checkUpdates.set(checkUpdatesBool)
        onlyDirect.set(onlyDirectBool)
        downloadSources.set(downloadSourcesBool)
        excludeBuildscript.set(excludeBuildscriptBool)
        stableOnly.set(stableOnlyBool)
        skipUnmatchedProject.set(mcpProp("skipUnmatchedProjects") == "true")

        versionFilterValue?.let { versionFilter.set(it) }
        targetConfigName?.let { targetConfig.set(it) }
        targetSourceSetName?.let { targetSourceSet.set(it) }
        dependencyFilterValue?.let { dependencyFilter.set(it) }

        projectPath.set(proj.path)
        projectDisplayName.set(proj.displayName)

        fun targetSourceSetConfigurationNames() = collectTargetSourceSetConfigurationNames(proj, targetSourceSetName)
        fun scopedProjectConfigurations() =
            projectConfigurationsForScope(proj.configurations, targetConfigName, targetSourceSetName, targetSourceSetConfigurationNames())

        fun scopedBuildscriptConfigurations() =
            buildscriptConfigurationsForScope(proj.buildscript.configurations, targetConfigName, targetSourceSetName, excludeBuildscriptBool)

        val scopedProjectInfo = proj.provider { collectDependencyInfo(scopedProjectConfigurations(), dependencyFilterRegex) }
        val scopedBuildscriptInfo = proj.provider { collectDependencyInfo(scopedBuildscriptConfigurations(), dependencyFilterRegex) }

        // Project and build-classpath candidates, kept apart because build-classpath components are looked up
        // through the build script's repositories, which hold the plugin repositories, never the project's.
        val scopedCandidates = proj.provider {
            val projectInfo = scopedProjectInfo.get()
            val buildscriptInfo = scopedBuildscriptInfo.get()
            val directDependencies = projectInfo.directDependencies + buildscriptInfo.directDependencies
            fun McpDependencyReportTask.DependencyInfo.inScope() =
                allUniqueModuleComponents.filter { it.matchesRequestedScope(dependencyFilterRegex, onlyDirectBool, directDependencies) }
            projectInfo.inScope() to buildscriptInfo.inScope()
        }

        fun updateCheckOf(
            candidates: List<McpDependencyReportTask.ModuleDependencyInfo>,
            configurations: org.gradle.api.artifacts.ConfigurationContainer,
            dependencies: org.gradle.api.artifacts.dsl.DependencyHandler
        ): McpUpdateCheck {
            if (candidates.isEmpty()) return McpUpdateCheck(emptyMap(), emptyMap())
            val updatesConfig = configurations.detachedConfiguration()
            // A pre-release the project already uses stays a candidate, so stable-only never offers a downgrade from it.
            val versionsInUse = candidates.mapTo(HashSet()) { "${it.id.group}:${it.id.module}:${it.id.version}" }
            val versionRegex = versionFilterValue?.let { Regex(it) }
            val rejectedByRules = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
            updatesConfig.resolutionStrategy.componentSelection {
                all {
                    val module = "${candidate.group}:${candidate.module}"
                    if (stableOnlyBool) {
                        val version = candidate.version
                        if (McpDependencyReportTask.isPreReleaseVersion(version) && "$module:$version" !in versionsInUse) {
                            rejectedByRules.add(module)
                            reject("Version '$version' is not stable")
                        }
                    }
                    if (versionRegex != null) {
                        if (!candidate.version.matches(versionRegex)) {
                            rejectedByRules.add(module)
                            reject("Version '${candidate.version}' does not match the provided filter regex: $versionFilterValue")
                        }
                    }
                }
            }

            candidates.forEach {
                val id = it.id
                val dep = dependencies.create("${id.group}:${id.module}:+") {
                    (this as org.gradle.api.artifacts.ExternalModuleDependency).isTransitive = false
                }
                updatesConfig.dependencies.add(dep)
            }
            updatesConfig.resolutionStrategy.cacheDynamicVersionsFor(0, "seconds")

            val latest = LinkedHashMap<String, String>()
            val failures = LinkedHashMap<String, String>()
            try {
                val result = updatesConfig.incoming.resolutionResult
                result.allComponents.forEach {
                    val id = it.id
                    if (id is org.gradle.api.artifacts.component.ModuleComponentIdentifier) {
                        latest["${id.group}:${id.module}"] = id.version
                    }
                }
                // Read from this resolution only: a second one would find a failing repository already disabled.
                result.root.dependencies.forEach {
                    val requested = it.requested
                    if (it is org.gradle.api.artifacts.result.UnresolvedDependencyResult && requested is org.gradle.api.artifacts.component.ModuleComponentSelector) {
                        val module = "${requested.group}:${requested.module}"
                        // Every version the repositories list was rejected by the rules above: the check worked and found nothing to offer.
                        // A repository that errors fails with another exception, so that stays a failed check.
                        val noVersionAllowed = module in rejectedByRules && it.failure.javaClass.simpleName == "ModuleVersionNotFoundException"
                        if (!noVersionAllowed) failures.putIfAbsent(module, McpDependencyReportTask.resolutionFailureReason(it.failure))
                    }
                }
            } catch (e: Exception) {
                val reason = McpDependencyReportTask.resolutionFailureReason(e)
                candidates.forEach {
                    val key = "${it.id.group}:${it.id.module}"
                    if (key !in latest) failures.putIfAbsent(key, reason)
                }
            }
            return McpUpdateCheck(latest, failures)
        }

        fun sourcesFilesOf(
            candidates: List<McpDependencyReportTask.ModuleDependencyInfo>,
            configurations: org.gradle.api.artifacts.ConfigurationContainer,
            dependencies: org.gradle.api.artifacts.dsl.DependencyHandler
        ): Map<String, String> {
            if (candidates.isEmpty()) return emptyMap()
            val sourcesConfig = configurations.detachedConfiguration()
            candidates.forEach {
                val id = it.id
                val dep = dependencies.create("${id.group}:${id.module}:${id.version}:sources@jar") {
                    (this as org.gradle.api.artifacts.ExternalModuleDependency).isTransitive = false
                }
                sourcesConfig.dependencies.add(dep)
            }

            return buildMap {
                try {
                    sourcesConfig.resolvedConfiguration.lenientConfiguration.artifacts.forEach {
                        val id = it.moduleVersion.id
                        val path = it.file.absolutePath
                        put("${id.group}:${id.name}:${id.version}", path)
                    }
                } catch (e: Exception) {
                    println("[gradle-mcp] [ERROR] Failed to resolve sources configuration: ${e.message}")
                }
            }
        }

        configurationsMetadata.set(proj.provider {
            extractConfigurationsMetadata(proj.configurations)
        })

        // Resolved once each, since both the graphs and the failures are read from one resolution.
        val projectResolution = lazy { resolveConfigurations(scopedProjectConfigurations(), "") }
        configurationsGraphs.set(proj.provider { projectResolution.value.graphs })
        configurationFailures.set(proj.provider { projectResolution.value.failures })

        buildscriptConfigurationsMetadata.set(proj.provider {
            extractConfigurationsMetadata(proj.buildscript.configurations)
        })

        val buildscriptResolution = lazy { resolveConfigurations(scopedBuildscriptConfigurations(), McpDependencyReportTask.BUILDSCRIPT_PREFIX) }
        buildscriptConfigurationsGraphs.set(proj.provider { buildscriptResolution.value.graphs })
        buildscriptConfigurationFailures.set(proj.provider { buildscriptResolution.value.failures })

        // Checked once each, since both the latest versions and the failures are read from one resolution.
        val updateCheck = lazy {
            if (checkUpdatesBool) {
                val (projectCandidates, buildscriptCandidates) = scopedCandidates.get()
                val buildscriptCheck = updateCheckOf(buildscriptCandidates, proj.buildscript.configurations, proj.buildscript.dependencies)
                val projectCheck = updateCheckOf(projectCandidates, proj.configurations, proj.dependencies)
                val latest = buildscriptCheck.latestVersions + projectCheck.latestVersions
                // A module with a latest version from the other scope wasn't failed, as `isUpdateCheckComplete` decides the mark.
                val failures = LinkedHashMap(buildscriptCheck.failures)
                projectCheck.failures.forEach { (module, reason) -> failures.putIfAbsent(module, reason) }
                McpUpdateCheck(latest, failures.filterKeys { it !in latest })
            } else {
                McpUpdateCheck(emptyMap(), emptyMap())
            }
        }
        latestVersions.set(proj.provider { updateCheck.value.latestVersions })
        updateCheckFailures.set(proj.provider { updateCheck.value.failures })

        sourcesFiles.set(proj.provider {
            if (downloadSourcesBool) {
                val (projectCandidates, buildscriptCandidates) = scopedCandidates.get()
                sourcesFilesOf(buildscriptCandidates, proj.buildscript.configurations, proj.buildscript.dependencies) +
                        sourcesFilesOf(projectCandidates, proj.configurations, proj.dependencies)
            } else {
                emptyMap()
            }
        })

        repositories.set(proj.provider {
            proj.repositories.mapNotNull {
                if (it is org.gradle.api.artifacts.repositories.MavenArtifactRepository) McpRepositoryData(it.name, it.url?.toString() ?: "unknown")
                else if (it is org.gradle.api.artifacts.repositories.IvyArtifactRepository) McpRepositoryData(it.name, it.url?.toString() ?: "unknown")
                else null
            }
        })
        buildscriptRepositories.set(proj.provider {
            proj.buildscript.repositories.mapNotNull {
                if (it is org.gradle.api.artifacts.repositories.MavenArtifactRepository) McpRepositoryData(it.name, it.url?.toString() ?: "unknown")
                else if (it is org.gradle.api.artifacts.repositories.IvyArtifactRepository) McpRepositoryData(it.name, it.url?.toString() ?: "unknown")
                else null
            }
        })

        val javaSourceSetMetadata = proj.provider {
            McpJvmMetadataHelpers.mcpCollectJavaSourceSetMetadata(proj)
        }
        val kotlinSourceSetMetadata = proj.provider {
            McpJvmMetadataHelpers.mcpCollectKotlinSourceSetMetadata(proj)
        }

        sourceSets.set(javaSourceSetMetadata)
        kotlinSourceSets.set(kotlinSourceSetMetadata)

        // Only the source tools read the JDK; a toolchain lookup can provision one, so other reports skip it.
        if (mcpProp("skipJdk") != "true") {
            val detectedJdk = proj.provider { McpJvmMetadataHelpers.mcpDetectJdk(proj, javaSourceSetMetadata.get(), kotlinSourceSetMetadata.get()) }
            jdkHome.set(detectedJdk.map { it?.first ?: "" })
            jdkVersion.set(detectedJdk.map { it?.second ?: "" })
        }
    }
}
