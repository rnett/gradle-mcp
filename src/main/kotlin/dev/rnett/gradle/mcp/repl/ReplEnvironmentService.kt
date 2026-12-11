package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.BuildConfig
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.gradle.GradleInvocationArguments
import dev.rnett.gradle.mcp.gradle.GradleProjectRoot
import dev.rnett.gradle.mcp.gradle.GradleProvider
import dev.rnett.gradle.mcp.gradle.build.BoundedWait
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import dev.rnett.gradle.mcp.gradle.build.awaitFinishedStoppingOnCancel
import dev.rnett.gradle.mcp.tools.InitScriptNames
import dev.rnett.gradle.mcp.tools.toOutputString
import org.slf4j.LoggerFactory
import kotlin.time.Duration

interface ReplEnvironmentService {
    /**
     * Runs the project's Gradle build that compiles the source set and prints the session's classpaths.
     *
     * @param handOffAfter how long to wait on that build before returning its Build ID and leaving it running, or null to wait until it finishes
     */
    context(progress: ProgressReporter)
    suspend fun resolveReplEnvironment(
        projectRoot: GradleProjectRoot,
        projectPath: String,
        sourceSet: String,
        additionalDependencies: List<String>,
        handOffAfter: Duration?
    ): BoundedWait<ReplConfigWithJava>
}

data class ReplConfigWithJava(
    val config: ReplConfig,
    val javaExecutable: String,
    /** The worker's libraries and the session's Kotlin compiler, which the project's Gradle resolved. */
    val workerClasspath: List<String>
)

class DefaultReplEnvironmentService(private val gradle: GradleProvider) : ReplEnvironmentService {

    companion object {
        private val LOGGER = LoggerFactory.getLogger(DefaultReplEnvironmentService::class.java)
    }

    context(progress: ProgressReporter)
    override suspend fun resolveReplEnvironment(
        projectRoot: GradleProjectRoot,
        projectPath: String,
        sourceSet: String,
        additionalDependencies: List<String>,
        handOffAfter: Duration?
    ): BoundedWait<ReplConfigWithJava> {
        progress.report(0.0, 1.0, "Resolving REPL environment...")
        val taskPath = if (projectPath == ":") ":resolveReplEnvironment" else "$projectPath:resolveReplEnvironment"

        val running = gradle.runBuild(
            projectRoot,
            GradleInvocationArguments(
                additionalArguments = listOf(
                    taskPath,
                    "-Pgradle-mcp.repl.project=$projectPath",
                    "-Pgradle-mcp.repl.sourceSet=$sourceSet",
                    "-Pgradle-mcp.repl.additionalDependencies=${additionalDependencies.joinToString(";|;")}",
                    "-Pgradle-mcp.repl.fallbackKotlinVersion=${BuildConfig.REPL_FALLBACK_KOTLIN_VERSION}",
                    "-Pgradle-mcp.repl.workerDependencies=${BuildConfig.REPL_WORKER_DEPENDENCIES}"
                ),
                requestedInitScripts = listOf(InitScriptNames.REPL_ENV)
            ),
            progress = progress
        )

        val finished = running.awaitFinishedStoppingOnCancel(handOffAfter) ?: return BoundedWait.HandedOff(running.id)
        if (finished.outcome !is BuildOutcome.Success) {
            throw RuntimeException("Failed to resolve REPL environment because Gradle task failed:\n${finished.toOutputString()}")
        }

        val environment = ReplEnvironmentOutput(finished.consoleOutput.toString())
        val javaExecutable = environment.javaExecutable
            ?: throw RuntimeException(
                "No JVM target available for source set '$sourceSet' in project '$projectPath'. " +
                        "Ensure that the project has a JVM target (e.g., via the `kotlin(\"jvm\")` or `java` plugin) " +
                        "and that the source set exists."
            )

        return BoundedWait.Finished(ReplConfigWithJava(environment.toConfig(), javaExecutable, environment.workerClasspath))
    }
}

/**
 * The `[gradle-mcp] [repl-env] key=value` lines the REPL environment init script prints.
 */
internal class ReplEnvironmentOutput(output: String) {
    private val entries: List<Pair<String, String>> = output.lines()
        .filter { it.contains(ENV_MARKER) }
        .map { it.substringAfter(ENV_MARKER).trimStart() }
        .map { it.substringBefore('=') to it.substringAfter('=', "") }

    private fun single(key: String): String? = entries.firstOrNull { it.first == key }?.second
    private fun list(key: String): List<String> = single(key)?.split(";")?.filter { it.isNotBlank() }.orEmpty()

    val javaExecutable: String? get() = single("javaExecutable")
    val workerClasspath: List<String> get() = list("workerClasspath")

    fun toConfig() = ReplConfig(
        classpath = list("classpath"),
        pluginsClasspath = list("pluginsClasspath"),
        compilerPluginOptions = entries.filter { it.first == "compilerPluginOption" }.mapNotNull { parsePluginOption(it.second) },
        compilerArgs = list("compilerArgs") + languageSettingArgs(),
        kotlinVersion = single("kotlinVersion")
    )

    // Expected format: pluginId:optionName=value. Older KGPs give it with the `plugin:` prefix the worker adds.
    private fun parsePluginOption(option: String): KotlinCompilerPluginOption? {
        val pluginId = option.removePrefix("plugin:").substringBefore(':', "")
        val nameAndValue = option.removePrefix("plugin:").substringAfter(':', "")
        if (pluginId.isEmpty() || '=' !in nameAndValue) return null
        return KotlinCompilerPluginOption(pluginId, nameAndValue.substringBefore('='), nameAndValue.substringAfter('='))
    }

    private fun languageSettingArgs(): List<String> = buildList {
        single("languageVersion")?.let { addAll(listOf("-language-version", atLeastKotlin2(it))) }
        single("apiVersion")?.let { addAll(listOf("-api-version", it)) }
        list("optIn").forEach { add("-opt-in=$it") }
        if (single("progressiveMode") == "true") add("-progressive")
    }

    // Below 2.0, Kotlin's K2 REPL runs with every language feature since 2.0 turned off, a mode Kotlin's own REPL tests skip
    // (design/research/kotlin-version-compat.md, "Language and API versions").
    private fun atLeastKotlin2(languageVersion: String): String =
        if ((languageVersion.substringBefore('.').toIntOrNull() ?: 2) < 2) "2.0" else languageVersion

    companion object {
        private const val ENV_MARKER = "[gradle-mcp] [repl-env]"
    }
}
