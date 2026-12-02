package dev.rnett.gradle.mcp.gradle

import dev.rnett.gradle.mcp.tools.GradlePathUtils
import dev.rnett.gradle.mcp.utils.EnvProvider
import dev.rnett.gradle.mcp.utils.OS
import io.github.smiley4.schemakenerator.core.annotations.Description
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.gradle.tooling.model.ProjectIdentifier
import kotlin.io.path.absolute

/**
 * The Gradle property that disables interactive console prompting. When set to `false`, Gradle
 * does not prompt the user for input on the console and uses default values instead, which is
 * appropriate for automated environments such as AI agents.
 */
internal const val DISABLE_INTERACTIVE_CONSOLE_PROP = "org.gradle.console.interactive"

fun ProjectIdentifier.matches(root: GradleProjectRoot, projectPath: GradleProjectPath): Boolean =
    buildIdentifier.rootDir.toPath().absolute() == GradlePathUtils.getRootProjectPath(root) && this.projectPath == projectPath.path

@Serializable
@Description("Additional arguments to configure the Gradle process.")
data class GradleInvocationArguments(
    /**
     * Additional environment variables to set for the Gradle process. 
     * These will be merged with the inherited environment according to [envSource].
     */
    @Description("Environment variables to add to the Gradle process's environment.")
    val additionalEnvVars: Map<String, String> = emptyMap(),

    /**
     * Additional system properties (passed via -D) to set for the Gradle process.
     */
    @Description("System properties to set for the Gradle process. None are inherited from the server.")
    val additionalSystemProps: Map<String, String> = emptyMap(),

    /**
     * Additional JVM arguments to set for the Gradle process.
     */
    @Description("JVM arguments for the Gradle process.")
    val additionalJvmArgs: List<String> = emptyList(),

    /**
     * Raw command line arguments to pass to the Gradle process.
     */
    @Description("Arguments added to the Gradle command line.")
    val additionalArguments: List<String> = emptyList(),

    /**
     * Whether to attempt to publish a Develocity Build Scan by using the '--scan' argument.
     */
    @Description("Publishes a build scan (`--scan`) and returns its URL. Use only with the developer's agreement: the server accepts Gradle's terms of service for them, and the build's data leaves the machine, to scans.gradle.com or to the company's own Develocity server when the build configures one.")
    val publishScan: Boolean = false,

    /**
     * Specifies where to inherit base environment variables from.
     */
    @Description("Where the build's environment variables come from: INHERIT (default) takes the server's, SHELL starts a shell and reads its variables, and NONE starts empty. Use SHELL when variables such as JDK paths are missing, which happens when the server started before the shell's environment was loaded.")
    val envSource: EnvSource = EnvSource.INHERIT,

    /**
     * The path to the Java home directory to use for the Gradle daemon.
     *
     * When provided, it takes precedence over the project's daemon JVM settings
     * (`gradle/gradle-daemon-jvm.properties` and `org.gradle.java.home`) and over `JAVA_HOME` from
     * the environment — even if those settings contain invalid values, because the same home is
     * also passed as an `org.gradle.java.home` build argument. A path that is not an existing
     * directory fails the call before the build starts.
     *
     * When omitted, the project's daemon JVM settings take precedence, then `JAVA_HOME` from the
     * environment (see [envSource]), then the Tooling API default.
     */
    @Description("The path to the Java home directory to use for the Gradle daemon. When provided, it takes precedence over the project's daemon JVM settings (gradle/gradle-daemon-jvm.properties and org.gradle.java.home) and over JAVA_HOME from the environment, even if those settings contain invalid values. A path that is not an existing directory fails the call. When omitted, the project's daemon JVM settings take precedence, then JAVA_HOME from the environment (see envSource), then the Tooling API default.")
    val javaHome: String? = null,

    /**
     * Internal list of init script names to be loaded.
     */
    @Description("The names of the init scripts to load. Defaults to empty list.")
    @Transient
    val requestedInitScripts: List<String> = emptyList()
) {
    operator fun plus(other: GradleInvocationArguments): GradleInvocationArguments {
        return GradleInvocationArguments(
            additionalEnvVars = additionalEnvVars + other.additionalEnvVars,
            additionalSystemProps = additionalSystemProps + other.additionalSystemProps,
            additionalJvmArgs = additionalJvmArgs + other.additionalJvmArgs,
            additionalArguments = additionalArguments + other.additionalArguments,
            publishScan = publishScan || other.publishScan,
            envSource = if (other.envSource != EnvSource.INHERIT) other.envSource else envSource,
            javaHome = other.javaHome ?: javaHome,
            requestedInitScripts = requestedInitScripts + other.requestedInitScripts
        )
    }

    fun renderCommandLine(): String = buildString {
        if (javaHome != null) {
            append("JAVA_HOME=$javaHome ")
        }
        additionalEnvVars.forEach { (k, v) ->
            append("$k=$v ")
        }
        if (additionalJvmArgs.isNotEmpty() || additionalSystemProps.isNotEmpty()) {
            append("java ")
            additionalJvmArgs.forEach { a ->
                append("$a ")
            }
            additionalSystemProps.forEach { (k, v) ->
                append("-D$k=$v ")
            }
        }
        append("gradle ")
        allAdditionalArguments.forEach { a ->
            append(a).append(" ")
        }
    }.trim()

    fun actualEnvVars(envProvider: EnvProvider): Map<String, String> {
        val base = when (envSource) {
            EnvSource.NONE -> emptyMap()
            EnvSource.INHERIT -> envProvider.getInheritedEnvironment()
            EnvSource.SHELL -> envProvider.getShellEnvironment()
        }

        if (additionalEnvVars.isEmpty()) return base

        if (!OS.isWindows) return base + additionalEnvVars

        val result = base.toMutableMap()
        additionalEnvVars.forEach { (k, v) ->
            val existingKey = result.keys.find { it.equals(k, ignoreCase = true) }
            if (existingKey != null) {
                result.remove(existingKey)
            }
            result[k] = v
        }
        return result
    }

    @Transient
    val allAdditionalArguments = additionalArguments +
            (if (publishScan && "--scan" !in additionalArguments) listOf("--scan") else emptyList())

    /**
     * Returns a copy of these arguments with Gradle's interactive console prompting disabled by
     * setting the [DISABLE_INTERACTIVE_CONSOLE_PROP] Gradle property to `false`. Unlike a CLI
     * option, passing this as a system property is harmless to Gradle versions that predate it, so
     * no version gating is required. A value that is already present (passed explicitly by the
     * caller) is never overridden.
     */
    fun withInteractiveConsoleDisabled(): GradleInvocationArguments {
        if (additionalSystemProps[DISABLE_INTERACTIVE_CONSOLE_PROP] != null) return this
        return copy(additionalSystemProps = additionalSystemProps + (DISABLE_INTERACTIVE_CONSOLE_PROP to "false"))
    }

    val isHelp: Boolean
        get() = "--help" in allAdditionalArguments || "-h" in allAdditionalArguments

    val isVersion: Boolean
        get() = "--version" in allAdditionalArguments || "-v" in allAdditionalArguments

    fun withInitScript(name: String) = copy(requestedInitScripts = requestedInitScripts + name)

    companion object {
        val DEFAULT = GradleInvocationArguments()
    }
}

@Serializable
enum class EnvSource {
    NONE,
    INHERIT,
    SHELL
}

@JvmInline
@Serializable
@Description("The file system path of the Gradle project's root directory, where the gradlew script and settings.gradle(.kts) files are located.")
value class GradleProjectRoot(val projectRoot: String)

@JvmInline
@Serializable
@Description("The Gradle project path, e.g. :project-a:subproject-b. ':' is the root project.  Defaults to ':'")
value class GradleProjectPath(private val projectPath: String) {
    companion object {
        val DEFAULT = GradleProjectPath(":")
    }

    val path get() = ':' + projectPath.trim(':')

    val isRootProject get() = projectPath.isBlank() || projectPath == ":"

    fun taskPath(task: String): String = buildString {
        append(path)
        if (!isRootProject)
            append(':')
        append(task.trimStart(':'))
    }

    override fun toString(): String {
        return path
    }
}