import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.artifacts.Configuration
import org.gradle.api.attributes.Attribute
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.SourceSet
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.jvm.toolchain.JavaToolchainService

/**
 * Task to resolve the REPL environment for a specific source set in a project.
 * It outputs the project root, classpath, java executable, compiler plugins, and compiler arguments.
 */
abstract class ResolveReplEnvironmentTask : DefaultTask() {
    @get:Input
    abstract val targetSourceSet: Property<String>

    @get:InputFiles
    abstract val runtimeClasspath: ConfigurableFileCollection

    @get:Input
    @get:Optional
    abstract val javaExecutable: Property<String>

    @get:Input
    @get:Optional
    abstract val pluginsClasspath: org.gradle.api.provider.SetProperty<String>

    @get:Input
    @get:Optional
    abstract val compilerPluginOptions: org.gradle.api.provider.ListProperty<String>

    @get:Input
    @get:Optional
    abstract val compilerArgs: org.gradle.api.provider.ListProperty<String>

    @get:Input
    @get:Optional
    abstract val languageSettings: org.gradle.api.provider.MapProperty<String, String>

    @get:Input
    abstract val projectRootPath: Property<String>

    /** The Kotlin version the session compiles with. */
    @get:Input
    abstract val kotlinVersion: Property<String>

    /** The REPL worker's libraries and the session's Kotlin compiler, which the worker runs on. */
    @get:InputFiles
    abstract val workerClasspath: ConfigurableFileCollection

    @TaskAction
    fun resolve() {
        println("[gradle-mcp] [PROGRESS] [RESOLUTION]: TOTAL: 2")
        println("[gradle-mcp] [PROGRESS] [RESOLUTION]: 0/2: Resolving runtime classpath")
        val currentClasspathFiles = runtimeClasspath.files
        println("[gradle-mcp] [PROGRESS] [RESOLUTION]: 1/2: Resolving Kotlin ${kotlinVersion.get()} for the REPL")
        val workerClasspathFiles = workerClasspath.files
        println("[gradle-mcp] [PROGRESS] [RESOLUTION]: 2/2: Resolved the REPL's classpaths")

        // Output format is recognized by the gradle-mcp client
        println("[gradle-mcp] [repl-env] projectRoot=${projectRootPath.get()}")
        println("[gradle-mcp] [repl-env] kotlinVersion=${kotlinVersion.get()}")
        println("[gradle-mcp] [repl-env] workerClasspath=${workerClasspathFiles.joinToString(";") { it.absolutePath }}")
        println("[gradle-mcp] [repl-env] classpath=${currentClasspathFiles.joinToString(";") { it.absolutePath }}")
        println("[gradle-mcp] [repl-env] javaExecutable=${javaExecutable.getOrElse(System.getProperty("java.home") + "/bin/java")}")
        println("[gradle-mcp] [repl-env] pluginsClasspath=${pluginsClasspath.getOrElse(emptySet()).joinToString(";")}")
        // One line per option, since a value may hold any separator.
        compilerPluginOptions.getOrElse(emptyList()).forEach { println("[gradle-mcp] [repl-env] compilerPluginOption=$it") }
        println("[gradle-mcp] [repl-env] compilerArgs=${compilerArgs.getOrElse(emptyList()).joinToString(";")}")
        languageSettings.getOrElse(emptyMap()).forEach { (key, value) -> println("[gradle-mcp] [repl-env] $key=$value") }
    }
}



/**
 * Helper to safely call a method via reflection.
 */
object ReplEnvHelpers {
fun callMethod(receiver: Any, methodName: String, args: Array<Any?> = emptyArray(), throwIfNotFound: Boolean = true): Any? {
    try {
        val method = receiver.javaClass.methods.find { it.name == methodName && it.parameterCount == args.size }
        if (method != null) {
            method.isAccessible = true
            return method.invoke(receiver, *args)
        }

        if (throwIfNotFound) {
            throw GradleException("Method $methodName not found on ${receiver.javaClass.name}")
        }
        return null
    } catch (e: Throwable) {
        if (throwIfNotFound) throw e
        return null
    }
}

/**
 * Helper to safely get a property via a getter method.
 */
fun getProperty(receiver: Any, propertyName: String, throwIfNotFound: Boolean = false): Any? {
    val getterName = "get" + propertyName.replaceFirstChar { it.uppercase() }
    val value = callMethod(receiver, getterName, throwIfNotFound = false)
    if (value != null) return value

    try {
        val field = receiver.javaClass.getDeclaredField(propertyName)
        field.isAccessible = true
        return field.get(receiver)
    } catch (e: Throwable) {
        if (throwIfNotFound) {
            throw GradleException("Property $propertyName not found on ${receiver.javaClass.name}", e)
        }
        return null
    }
}

/**
 * Resolves Kotlin compiler options from a Kotlin compilation or task.
 * Just gets the freeCompilerArgs.
 */
fun resolveKotlinCompilerOptions(task: Task): List<String> {
    val args = mutableListOf<String>()
    try {
        // 1. Try compilerOptions (KGP 1.7+)
        val compilerOptions = callMethod(task, "getCompilerOptions", throwIfNotFound = false)
        if (compilerOptions != null) {
            val freeCompilerArgs = try {
                getProperty(compilerOptions, "freeCompilerArgs", throwIfNotFound = false)
            } catch (e: Throwable) {
                null
            }
            if (freeCompilerArgs != null) {
                if (freeCompilerArgs is org.gradle.api.provider.Provider<*>) {
                    val value = freeCompilerArgs.orNull
                    if (value is List<*>) {
                        args.addAll(value.map { it.toString() })
                    }
                } else if (freeCompilerArgs is List<*>) {
                    args.addAll(freeCompilerArgs.map { it.toString() })
                }
            }

            val jvmTargetProperty = try {
                getProperty(compilerOptions, "jvmTarget", throwIfNotFound = false)
            } catch (e: Throwable) {
                null
            }
            if (jvmTargetProperty != null && jvmTargetProperty is org.gradle.api.provider.Provider<*>) {
                val jvmTargetValue = jvmTargetProperty.orNull
                if (jvmTargetValue != null) {
                    val targetString = callMethod(jvmTargetValue, "getTarget", throwIfNotFound = false)?.toString()
                        ?: callMethod(jvmTargetValue, "getName", throwIfNotFound = false)?.toString()
                        ?: jvmTargetValue.toString()
                    if (!args.contains("-jvm-target")) {
                        args.add("-jvm-target")
                        args.add(targetString)
                    }
                }
            }
        }

        // 2. Try kotlinOptions (older KGP)
        val kotlinOptions = callMethod(task, "getKotlinOptions", throwIfNotFound = false)
        if (kotlinOptions != null) {
            // Only if not already added
            if (!args.contains("-jvm-target")) {
                val jvmTarget = getProperty(kotlinOptions, "jvmTarget", throwIfNotFound = false)?.toString()
                if (jvmTarget != null) {
                    args.add("-jvm-target")
                    args.add(jvmTarget)
                }
            }

            // Also freeCompilerArgs from kotlinOptions if we didn't get them from compilerOptions
            if (args.isEmpty() || (args.size == 2 && args[0] == "-jvm-target")) {
                val freeCompilerArgs = getProperty(kotlinOptions, "freeCompilerArgs", throwIfNotFound = false)
                if (freeCompilerArgs is List<*>) {
                    args.addAll(freeCompilerArgs.map { it.toString() })
                }
            }
        }

        // 3. Last fallback: task.freeCompilerArgs (very old KGP)
        if (args.isEmpty()) {
            val freeCompilerArgs = try {
                getProperty(task, "freeCompilerArgs", throwIfNotFound = false)
            } catch (e: Throwable) {
                null
            }
            if (freeCompilerArgs != null) {
                if (freeCompilerArgs is org.gradle.api.provider.Provider<*>) {
                    val value = freeCompilerArgs.orNull
                    if (value is List<*>) {
                        args.addAll(value.map { it.toString() })
                    }
                } else if (freeCompilerArgs is List<*>) {
                    args.addAll(freeCompilerArgs.map { it.toString() })
                }
            }
        }
    } catch (e: Throwable) {
        // ignore
    }
    return args
}

/**
 * Reads the compile task's language and API versions, opt-ins and progressive mode, those the project set, as
 * `languageVersion`, `apiVersion`, `optIn` (`;`-separated) and `progressiveMode`.
 */
fun resolveKotlinLanguageSettings(task: Task): Map<String, String> {
    val settings = mutableMapOf<String, String>()
    try {
        fun Any?.providedValue(): Any? = if (this is Provider<*>) orNull else this
        fun Any.versionString(): String = callMethod(this, "getVersion", throwIfNotFound = false)?.toString() ?: toString()

        val compilerOptions = callMethod(task, "getCompilerOptions", throwIfNotFound = false)
        if (compilerOptions != null) {
            getProperty(compilerOptions, "languageVersion").providedValue()?.let { settings["languageVersion"] = it.versionString() }
            getProperty(compilerOptions, "apiVersion").providedValue()?.let { settings["apiVersion"] = it.versionString() }
            (getProperty(compilerOptions, "optIn").providedValue() as? List<*>)?.takeIf { it.isNotEmpty() }?.let { settings["optIn"] = it.joinToString(";") }
            (getProperty(compilerOptions, "progressiveMode").providedValue() as? Boolean)?.let { settings["progressiveMode"] = it.toString() }
        } else {
            // Older KGP
            val kotlinOptions = callMethod(task, "getKotlinOptions", throwIfNotFound = false)
            if (kotlinOptions != null) {
                getProperty(kotlinOptions, "languageVersion")?.let { settings["languageVersion"] = it.toString() }
                getProperty(kotlinOptions, "apiVersion")?.let { settings["apiVersion"] = it.toString() }
            }
        }
    } catch (e: Throwable) {
        // ignore
    }
    return settings
}

/**
 * Resolves Kotlin compiler plugins classpath from a Kotlin compilation or task.
 */
fun resolveKotlinCompilerPlugins(task: Task): Set<String> {
    return try {
        val pluginClasspath = callMethod(task, "getPluginClasspath", throwIfNotFound = false) as? org.gradle.api.file.FileCollection
        pluginClasspath?.files?.map { it.absolutePath }?.toSet() ?: emptySet()
    } catch (e: Throwable) {
        emptySet()
    }
}

/**
 * Resolves Kotlin compiler plugin options from a Kotlin compilation or task.
 */
fun resolveKotlinCompilerPluginOptions(task: Task): List<String> {
    return try {
        val pluginOptions = callMethod(task, "getPluginOptions", throwIfNotFound = false)
        if (pluginOptions != null) {
            // KGP 2.3+ or using BaseKotlinCompile.pluginOptions
            if (pluginOptions is org.gradle.api.provider.ListProperty<*>) {
                val configs = pluginOptions.get()
                val allArgs = mutableListOf<String>()
                for (config in configs) {
                    @Suppress("UNCHECKED_CAST")
                    val optionsMap = config?.let { callMethod(it, "allOptions") } as? Map<String, List<Any>>
                    optionsMap?.forEach { (pluginId, options) ->
                        for (option in options) {
                            val key = getProperty(option, "key")?.toString()
                            val value = getProperty(option, "value")?.toString()
                            if (key != null && value != null) {
                                allArgs.add("$pluginId:$key=$value")
                            }
                        }
                    }
                }
                if (allArgs.isNotEmpty()) return allArgs
            }

            // Fallback for older KGP versions or different structures
            val arguments = callMethod(pluginOptions, "getArguments", throwIfNotFound = false)
            if (arguments is Iterable<*>) {
                return arguments.map { it.toString() }
            }

            val plugins = getProperty(pluginOptions, "plugins", throwIfNotFound = false)
            if (plugins is Iterable<*>) {
                val allArgs = mutableListOf<String>()
                for (plugin in plugins) {
                    if (plugin != null) {
                        val pluginArgs = callMethod(plugin, "getArguments", throwIfNotFound = false)
                        if (pluginArgs is Iterable<*>) {
                            allArgs.addAll(pluginArgs.map { it.toString() })
                        }
                    }
                }
                return allArgs
            }
        }
        emptyList()
    } catch (e: Throwable) {
        emptyList()
    }
}

private fun isA(type: Class<*>?, name: String): Boolean =
    type != null && (type.name == name || isA(type.superclass, name) || type.interfaces.any { isA(it, name) })

/**
 * The version of the Kotlin compiler the project's Kotlin compilations use: the Build Tools API's `compilerVersion`, which
 * defaults to the Kotlin Gradle plugin's version, or the plugin's version on KGPs without it. Null when neither can be read,
 * which only a KGP far below the REPL's floor gives.
 */
fun projectKotlinCompilerVersion(project: Project, kotlinExt: Any?): String? {
    (kotlinExt?.let { getProperty(it, "compilerVersion") } as? Provider<*>)?.orNull?.toString()?.let { return it }
    return project.plugins.firstNotNullOfOrNull { plugin ->
        if (isA(plugin.javaClass, "org.jetbrains.kotlin.gradle.plugin.KotlinBasePlugin")) callMethod(plugin, "getPluginVersion", throwIfNotFound = false)?.toString() else null
    }
}

/**
 * The Kotlin a session compiles with: the project's own when it's on the floor's release line or later, since Kotlin's K2 REPL
 * before it is too broken to use, and otherwise the floor release.
 */
fun sessionKotlinVersion(projectVersion: String?, floor: String): String {
    fun line(version: String) = version.split('.', '-').map { it.toIntOrNull() ?: 0 }.let { it.getOrElse(0) { 0 } to it.getOrElse(1) { 0 } }
    if (projectVersion == null) return floor
    val (projectMajor, projectMinor) = line(projectVersion)
    val (floorMajor, floorMinor) = line(floor)
    return if (projectMajor > floorMajor || (projectMajor == floorMajor && projectMinor >= floorMinor)) projectVersion else floor
}

fun copyAttributes(from: Configuration, to: Configuration) {
    from.attributes.keySet().forEach { key ->
        @Suppress("UNCHECKED_CAST")
        to.attributes.attribute(key as Attribute<Any>, from.attributes.getAttribute(key)!!)
    }
}

/**
 * The worker's classpath: Kotlin's compiler and scripting jars at [kotlinVersion] with the worker's own [libraries], in one
 * configuration so each library gets the newest version either side needs. It resolves with [attributesFrom]'s attributes,
 * so multiplatform libraries pick their JVM variants.
 */
fun workerClasspath(project: Project, kotlinVersion: String, libraries: List<String>, attributesFrom: Configuration?): Configuration {
    val compiler = listOf("kotlin-compiler-embeddable", "kotlin-scripting-compiler-embeddable", "kotlin-scripting-jvm")
        .map { "org.jetbrains.kotlin:$it:$kotlinVersion" }
    return project.configurations.detachedConfiguration(*(compiler + libraries).map { project.dependencies.create(it) }.toTypedArray()).apply {
        if (attributesFrom != null) copyAttributes(attributesFrom, this)
        // A project's verification metadata doesn't list the REPL's tooling, and every session would fail on it.
        resolutionStrategy.disableDependencyVerification()
    }
}

/**
 * The compilation's compiler plugins with every Kotlin artifact moved to [kotlinVersion], for a session that compiles with
 * another Kotlin than the project's: KGP's documented way to align plugins with another compiler. It extends KGP's plugin
 * classpath configuration for the compilation, named [kgpConfigurationName], and never changes it, since the project's own
 * compile in this build resolves it. Null when KGP has no configuration of that name.
 */
fun compilerPluginClasspathAt(project: Project, kgpConfigurationName: String, kotlinVersion: String): Configuration? {
    val kgpConfiguration = project.configurations.findByName(kgpConfigurationName) ?: return null
    return project.configurations.create("gradleMcpReplCompilerPluginClasspath") {
        isCanBeConsumed = false
        isCanBeResolved = true
        isTransitive = kgpConfiguration.isTransitive
        extendsFrom(kgpConfiguration)
        copyAttributes(kgpConfiguration, this)
        resolutionStrategy.eachDependency {
            if (requested.group == "org.jetbrains.kotlin") useVersion(kotlinVersion)
        }
        resolutionStrategy.disableDependencyVerification()
    }
}
}

run {
    val replTargetProject = gradle.startParameter.projectProperties["gradle-mcp.repl.project"] ?: ":"
    val replTargetSourceSet = gradle.startParameter.projectProperties["gradle-mcp.repl.sourceSet"] ?: "main"
    val replAdditionalDependencies = gradle.startParameter.projectProperties["gradle-mcp.repl.additionalDependencies"]
        ?.split(";|;")
        ?.filter { it.isNotBlank() }
        ?: listOf()
    // The REPL's floor: the Kotlin a session compiles with when the project's is older or its source set has no Kotlin.
    val replFallbackKotlinVersion = gradle.startParameter.projectProperties["gradle-mcp.repl.fallbackKotlinVersion"]
    val replWorkerDependencies = gradle.startParameter.projectProperties["gradle-mcp.repl.workerDependencies"]
        ?.split(";")
        ?.filter { it.isNotBlank() }
        ?: listOf()

// Not gradle.lifecycle.afterProject, which Gradle before 8.8 lacks. From an init script this registers on the build
// directly, so isolated projects doesn't report it as cross-project access.
gradle.afterProject {
    if (path == replTargetProject) {
        tasks.register<ResolveReplEnvironmentTask>("resolveReplEnvironment") {
                outputs.upToDateWhen { false }
                projectRootPath.set(project.rootDir.absolutePath)

                // Get Kotlin extension and source sets via reflection to avoid direct dependency
                val kotlinExt = project.extensions.findByName("kotlin")
                val kotlinSourceSets = kotlinExt?.let { ReplEnvHelpers.getProperty(it, "sourceSets") } as? NamedDomainObjectContainer<*>

                val sourceSets = project.extensions.findByType(SourceSetContainer::class.java)
                val javaSourceSet = sourceSets?.findByName(replTargetSourceSet)
                val kotlinSourceSet = kotlinSourceSets?.findByName(replTargetSourceSet)

                val javaToolchainService = project.extensions.findByType(JavaToolchainService::class.java)
                val javaPlugin = project.extensions.findByType(JavaPluginExtension::class.java)

                // 1. Resolve Java Executable (preferring Kotlin toolchain)
                val kotlinToolchainProvider = if (kotlinExt != null) {
                    (ReplEnvHelpers.getProperty(kotlinExt, "jvmToolchain") as? Provider<*>) ?: run {
                        // Try targets if it's KMP or just has targets
                        var found: Provider<*>? = null
                        val targets = ReplEnvHelpers.getProperty(kotlinExt, "targets") as? Iterable<*>
                        if (targets != null) {
                            for (target in targets) {
                                if (target != null) {
                                    val platformType = ReplEnvHelpers.callMethod(target, "getPlatformType", throwIfNotFound = false)?.toString()?.lowercase()
                                    if (platformType == "jvm") {
                                        found = ReplEnvHelpers.getProperty(target, "jvmToolchain") as? Provider<*>
                                        if (found != null) break
                                    }
                                }
                            }
                        }
                        found
                    }
                } else null

                if (javaToolchainService != null) {
                    if (kotlinToolchainProvider != null) {
                        javaExecutable.set(kotlinToolchainProvider.flatMap { spec ->
                            javaToolchainService.launcherFor(spec as org.gradle.jvm.toolchain.JavaToolchainSpec).map { it.executablePath.asFile.absolutePath }
                        })
                    } else if (javaPlugin != null) {
                        javaExecutable.set(javaToolchainService.launcherFor(javaPlugin.toolchain).map { it.executablePath.asFile.absolutePath })
                    }
                }

                // 2. Resolve Environment (Classpath, compiler args/plugins)

                /**
                 * Picks the session's Kotlin and resolves the worker's classpath at it. When that isn't the project's own
                 * Kotlin, the compilation's plugins, from KGP's configuration [pluginConfigurationName], are resolved again at
                 * it, and the language and API versions the project leaves unset default to its own Kotlin's, so snippets
                 * can't use what the project's compiler and stdlib lack. Call this after setting
                 * [ResolveReplEnvironmentTask.pluginsClasspath] from the compile task.
                 */
                fun configureSessionKotlin(
                    hasKotlinCompilation: Boolean,
                    runtimeConfiguration: Configuration?,
                    pluginConfigurationName: String,
                    projectLanguageSettings: Provider<Map<String, String>>?
                ): String {
                    val projectVersion = if (hasKotlinCompilation) ReplEnvHelpers.projectKotlinCompilerVersion(project, kotlinExt) else null
                    val floor = replFallbackKotlinVersion ?: throw GradleException("gradle-mcp.repl.fallbackKotlinVersion is not set")
                    val version = ReplEnvHelpers.sessionKotlinVersion(projectVersion, floor)
                    kotlinVersion.set(version)
                    workerClasspath.from(ReplEnvHelpers.workerClasspath(project, version, replWorkerDependencies, runtimeConfiguration))

                    val projectLine = projectVersion?.takeIf { it != version }?.split('.')?.take(2)?.joinToString(".")
                    val languageDefaults = projectLine?.let { mapOf("languageVersion" to it, "apiVersion" to it) }.orEmpty()
                    if (projectLanguageSettings != null) languageSettings.set(projectLanguageSettings.map { languageDefaults + it })

                    if (hasKotlinCompilation && version != projectVersion) {
                        ReplEnvHelpers.compilerPluginClasspathAt(project, pluginConfigurationName, version)?.let { plugins ->
                            pluginsClasspath.set(project.provider { plugins.files.map { it.absolutePath }.toSet() })
                        }
                    }
                    return version
                }

                fun String.capitalized() = replaceFirstChar { it.uppercase() }

                // Helper to configure from a compilation
                fun configureFromCompilation(compilation: Any) {
                    // Runtime classpath configuration
                    // Prefer the compilation's runtimeDependencyFiles FileCollection: for compilations whose associated
                    // Java source set is a test suite (e.g. kotlin("jvm") `test`), main output is only in the source
                    // set's runtimeClasspath FileCollection (which runtimeDependencyFiles mirrors), not in any
                    // resolvable configuration. Fall back to the configuration for compilations/KGP versions where
                    // runtimeDependencyFiles is null.
                    val runtimeDependencyFiles = ReplEnvHelpers.getProperty(compilation, "runtimeDependencyFiles") as? org.gradle.api.file.FileCollection
                    val confName = ReplEnvHelpers.getProperty(compilation, "runtimeDependencyConfigurationName") as? String ?: ReplEnvHelpers.getProperty(compilation, "compileDependencyConfigurationName") as? String
                    val conf = confName?.let { project.configurations.findByName(it) }

                    if (conf != null) {
                        if (replAdditionalDependencies.isNotEmpty()) {
                            val replClasspath = project.configurations.create("gradleMcpReplClasspath")
                            replClasspath.isCanBeResolved = true
                            replClasspath.extendsFrom(conf)
                            replAdditionalDependencies.forEach { dependency ->
                                replClasspath.dependencies.add(project.dependencies.create(dependency))
                            }
                            runtimeClasspath.from(replClasspath)
                            if (runtimeDependencyFiles != null) runtimeClasspath.from(runtimeDependencyFiles)
                        } else {
                            if (runtimeDependencyFiles != null) runtimeClasspath.from(runtimeDependencyFiles)
                            runtimeClasspath.from(conf)
                        }
                    } else if (runtimeDependencyFiles != null) {
                        runtimeClasspath.from(runtimeDependencyFiles)
                    }

                    // Add classes and resources from the compilation
                    val output = ReplEnvHelpers.getProperty(compilation, "output")
                    val classesDirs = output?.let { ReplEnvHelpers.getProperty(it, "classesDirs") } as? org.gradle.api.file.FileCollection
                    val resourcesDir = output?.let { ReplEnvHelpers.getProperty(it, "resourcesDir") }

                    if (classesDirs != null) runtimeClasspath.from(classesDirs)
                    if (resourcesDir != null) runtimeClasspath.from(resourcesDir)

                    val classesTaskName = ReplEnvHelpers.getProperty(compilation, "classesTaskName") as? String
                    if (classesTaskName != null) dependsOn(classesTaskName)

                    // Resolve Kotlin compile task for compiler args/plugins
                    val compileTaskProvider = ReplEnvHelpers.callMethod(compilation, "getCompileTaskProvider", throwIfNotFound = false) as? TaskProvider<out Task>
                    if (compileTaskProvider != null) {
                        compilerArgs.set(compileTaskProvider.map { ReplEnvHelpers.resolveKotlinCompilerOptions(it) })
                        pluginsClasspath.set(compileTaskProvider.map { ReplEnvHelpers.resolveKotlinCompilerPlugins(it) })
                        compilerPluginOptions.set(compileTaskProvider.map { ReplEnvHelpers.resolveKotlinCompilerPluginOptions(it) })
                    }

                    // KGP names each compilation's plugin classpath configuration by this rule, from 1.8.22 to 2.5.0.
                    val classifier = ReplEnvHelpers.getProperty(compilation, "target")?.let { ReplEnvHelpers.getProperty(it, "disambiguationClassifier") }?.toString()
                    val compilationName = (ReplEnvHelpers.getProperty(compilation, "compilationName") ?: ReplEnvHelpers.getProperty(compilation, "name")).toString()
                    val pluginConfigurationName = "kotlinCompilerPluginClasspath" + listOfNotNull(classifier, compilationName).joinToString("") { it.capitalized() }
                    configureSessionKotlin(
                        hasKotlinCompilation = true,
                        runtimeConfiguration = conf ?: ReplEnvHelpers.getProperty(compilation, "compileDependencyConfigurationName")?.let { project.configurations.findByName(it.toString()) },
                        pluginConfigurationName = pluginConfigurationName,
                        projectLanguageSettings = compileTaskProvider?.map { ReplEnvHelpers.resolveKotlinLanguageSettings(it) }
                    )

                    targetSourceSet.set(replTargetSourceSet)
                }

                // Helper to configure from a standard Java SourceSet
                fun configureFromJavaSourceSet(sourceSet: SourceSet) {
                    targetSourceSet.set(replTargetSourceSet)

                    // Try to find the corresponding Kotlin compile task to get compiler args/plugins
                    val kotlinTask = project.tasks.findByName("compile${replTargetSourceSet.replaceFirstChar { it.uppercase() }}Kotlin")
                        ?: project.tasks.findByName("compileKotlin")
                        ?: project.tasks.find { it.name.contains("Kotlin") && it.name.contains(replTargetSourceSet, ignoreCase = true) }

                    val runtimeConf = project.configurations.findByName(sourceSet.runtimeClasspathConfigurationName)

                    if (kotlinTask != null) {
                        compilerArgs.set(project.provider {
                            ReplEnvHelpers.resolveKotlinCompilerOptions(kotlinTask)
                        })

                        pluginsClasspath.set(project.provider {
                            ReplEnvHelpers.resolveKotlinCompilerPlugins(kotlinTask)
                        })

                        compilerPluginOptions.set(project.provider {
                            ReplEnvHelpers.resolveKotlinCompilerPluginOptions(kotlinTask)
                        })
                    } else {
                        // Infer JVM target from Java if no Kotlin task is found
                        compilerArgs.set(project.provider {
                            val target = if (javaPlugin != null) {
                                javaPlugin.toolchain.languageVersion.orNull?.asInt()?.toString()
                                    ?: javaPlugin.targetCompatibility.toString()
                            } else {
                                System.getProperty("java.specification.version")
                            }
                            if (target != null) {
                                listOf("-jvm-target", target)
                            } else {
                                emptyList()
                            }
                        })
                    }

                    val sessionKotlinVersion = configureSessionKotlin(
                        hasKotlinCompilation = kotlinTask != null,
                        runtimeConfiguration = runtimeConf,
                        pluginConfigurationName = "kotlinCompilerPluginClasspath${sourceSet.name.capitalized()}",
                        projectLanguageSettings = kotlinTask?.let { task -> project.provider { ReplEnvHelpers.resolveKotlinLanguageSettings(task) } }
                    )

                    // Snippets see only the session's classpath, so a source set without Kotlin needs a stdlib added.
                    val replDependencies = if (kotlinTask != null) replAdditionalDependencies else {
                        replAdditionalDependencies + "org.jetbrains.kotlin:kotlin-stdlib:$sessionKotlinVersion"
                    }

                    if (replDependencies.isNotEmpty()) {
                        val replClasspath = project.configurations.create("gradleMcpReplClasspath")
                        replClasspath.isCanBeResolved = true
                        if (runtimeConf != null) {
                            replClasspath.extendsFrom(runtimeConf)
                        } else {
                            // sourceSet.runtimeClasspath is a FileCollection, so we use from()
                            replClasspath.dependencies.add(project.dependencies.create(sourceSet.runtimeClasspath))
                        }
                        replDependencies.forEach { dependency ->
                            replClasspath.dependencies.add(project.dependencies.create(dependency))
                        }
                        runtimeClasspath.from(replClasspath)
                    } else {
                        runtimeClasspath.from(sourceSet.runtimeClasspath)
                    }

                    runtimeClasspath.from(sourceSet.output.classesDirs)
                    runtimeClasspath.from(sourceSet.output.resourcesDir)
                    dependsOn(sourceSet.classesTaskName)
                }

                // Execution logic
                var configured = false
                if (kotlinExt != null) {
                    val targets = ReplEnvHelpers.getProperty(kotlinExt, "targets") as? NamedDomainObjectCollection<*>
                    if (targets != null) {
                        // KMP project
                        outer@ for (target in targets) {
                            val platformType = ReplEnvHelpers.callMethod(target, "getPlatformType", throwIfNotFound = false)?.toString()?.lowercase()
                            if (platformType != "jvm") continue

                            val compilations = ReplEnvHelpers.getProperty(target, "compilations") as? NamedDomainObjectCollection<*> ?: continue
                            for (compilation in compilations) {
                                val allSourceSets = ReplEnvHelpers.callMethod(compilation, "getAllKotlinSourceSets", throwIfNotFound = false) as? Iterable<*>
                                if (allSourceSets != null) {
                                    for (ss in allSourceSets) {
                                        val ssName = ss?.let { ReplEnvHelpers.getProperty(it, "name") }?.toString()
                                        if (ssName == replTargetSourceSet) {
                                            configureFromCompilation(compilation)
                                            configured = true
                                            break@outer
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        // Kotlin-only project (non-KMP)
                        // Try to find the jvm target which is often present even in non-KMP kotlin-jvm projects
                        val target = ReplEnvHelpers.getProperty(kotlinExt, "target", throwIfNotFound = false) ?: ReplEnvHelpers.callMethod(kotlinExt, "getTargets", throwIfNotFound = false)?.let { (it as? Iterable<*>)?.firstOrNull() }
                        if (target != null) {
                            val compilations = ReplEnvHelpers.getProperty(target, "compilations") as? NamedDomainObjectCollection<*>
                            if (compilations != null) {
                                outer@ for (compilation in compilations) {
                                    val allSourceSets = ReplEnvHelpers.callMethod(compilation, "getAllKotlinSourceSets", throwIfNotFound = false) as? Iterable<*>
                                    if (allSourceSets != null) {
                                        for (ss in allSourceSets) {
                                            val ssName = ss?.let { ReplEnvHelpers.getProperty(it, "name") }?.toString()
                                            if (ssName == replTargetSourceSet) {
                                                configureFromCompilation(compilation)
                                                configured = true
                                                break@outer
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (!configured && javaSourceSet != null) {
                    // Java or Kotlin JVM project
                    configureFromJavaSourceSet(javaSourceSet)
                    configured = true
                }

                if (!configured) {
                    val availableSourceSets = (sourceSets?.names ?: emptySet()) + (kotlinSourceSets?.names ?: emptySet())
                    val message = if (replTargetSourceSet in availableSourceSets) {
                        "SourceSet '$replTargetSourceSet' found in project '$path', but it does not appear to be a JVM source set. REPL is only supported for JVM source sets."
                    } else {
                        "SourceSet '$replTargetSourceSet' not found in project '$path'. Available source sets: ${availableSourceSets.joinToString(", ")}"
                    }
                    throw GradleException(message)
                }
            }
        }
    }
}
