package dev.rnett.gradle.mcp.utils

import org.slf4j.LoggerFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

interface EnvProvider {
    fun getShellEnvironment(): Map<String, String>
    fun getInheritedEnvironment(): Map<String, String> = System.getenv()
}

/**
 * [base] with [additions] set over it. Windows ignores the case of variable names, so there an addition replaces a base
 * variable whose name differs only in case, such as `PATH` replacing `Path`, rather than sitting beside it.
 */
fun mergeEnvironment(base: Map<String, String>, additions: Map<String, String>): Map<String, String> {
    if (!OS.isWindows) return base + additions
    val result = base.toMutableMap()
    additions.forEach { (k, v) ->
        result.keys.removeAll { it.equals(k, ignoreCase = true) }
        result[k] = v
    }
    return result
}

object DefaultEnvProvider : EnvProvider {
    private val LOGGER = LoggerFactory.getLogger(DefaultEnvProvider::class.java)

    private const val RECOVERY_ADVICE =
        "Pass the missing variables in additionalEnvVars (or the JDK in javaHome), or use envSource INHERIT."

    // How long a read waits for the shell's output to end after the shell has exited.
    private val OUTPUT_GRACE = 2.seconds

    private fun parseEnvironment(output: String): Map<String, String> {
        val env = mutableMapOf<String, String>()
        output.lineSequence().forEach { line ->
            val index = line.indexOf('=')
            if (index != -1) {
                val key = line.substring(0, index)
                val value = line.substring(index + 1)
                env[key] = value
            }
        }
        return env
    }

    private val windowsEnvironmentScript by lazy {
        DefaultEnvProvider::class.java.getResource("/scripts/windows-environment.ps1")!!.readText()
    }

    /**
     * Runs the system's shell, started with [baseEnvironment], and parses the environment it prints; throws when the
     * command fails or takes longer than [timeout]. On macOS and Linux the user's `$SHELL` runs as a login interactive
     * shell, so it reads the same startup files a new terminal does, in a new session without a controlling terminal:
     * an interactive shell sharing the server's terminal can stop the server's process group or take the terminal
     * from the client.
     */
    internal fun readShellEnvironment(
        baseEnvironment: Map<String, String> = getInheritedEnvironment(),
        timeout: Duration = 15.seconds,
    ): Map<String, String> {
        if (OS.isWindows) {
            val encodedScript = Base64.getEncoder().encodeToString(windowsEnvironmentScript.toByteArray(Charsets.UTF_16LE))
            val command = listOf("powershell.exe", "-NoProfile", "-NonInteractive", "-EncodedCommand", encodedScript)
            val output = runForOutput(command, "powershell.exe", baseEnvironment, timeout, "PowerShell may be slow to start", endMarker = null)
            return parseEnvironment(output)
        }

        val markerId = UUID.randomUUID().toString().replace("-", "")
        val start = "GRADLE_MCP_ENV_START_$markerId"
        val end = "GRADLE_MCP_ENV_END_$markerId"
        val shell = loginShell(baseEnvironment)
        val description = "$shell -l -i -c"
        val command = sessionDetachCommand(baseEnvironment["PATH"]) +
                listOf(shell, "-l", "-i", "-c", "printf '%s' '$start'; /usr/bin/env -0; printf '%s' '$end'")
        val output = runForOutput(command, description, baseEnvironment, timeout, "a startup file may be waiting for input or the network", endMarker = end)
        return parseMarkedEnvironment(output, start, end)
            ?: error("$description printed no environment: a startup file may exit, exec another program or change how the command runs. $RECOVERY_ADVICE")
    }

    internal fun loginShell(baseEnvironment: Map<String, String>): String =
        baseEnvironment["SHELL"]?.takeIf { it.isNotBlank() }
            ?: error("SHELL is not set in the server's environment, so the user's shell is unknown. $RECOVERY_ADVICE")

    /**
     * The command that runs the rest of the command line in a new session: `setsid` from [path], else `/usr/bin/perl`
     * (macOS has no `setsid`). Both exec in place, since a child of the server isn't a process group leader.
     */
    internal fun sessionDetachCommand(path: String?, perl: File = File("/usr/bin/perl")): List<String> {
        val setsid = path.orEmpty().split(File.pathSeparatorChar)
            .filter { it.isNotEmpty() }
            .map { File(it, "setsid") }
            .firstOrNull { it.isFile && it.canExecute() }
        if (setsid != null) return listOf(setsid.absolutePath)
        if (perl.isFile && perl.canExecute()) {
            // POSIX::setsid returns -1 on failure, which Perl counts as true.
            return listOf(perl.path, "-MPOSIX", "-e", "(POSIX::setsid() != -1) || die \"setsid: \$!\"; exec { \$ARGV[0] } @ARGV or die \"exec: \$!\"", "--")
        }
        error("Neither setsid on PATH nor /usr/bin/perl was found, so the shell can't be started apart from the server's terminal. $RECOVERY_ADVICE")
    }

    /**
     * The variables `env -0` printed between [start] and [end] in [output], or null when either marker is missing or
     * nothing is between them. Anything around the markers, such as a startup file's banner, is ignored.
     */
    internal fun parseMarkedEnvironment(output: String, start: String, end: String): Map<String, String>? {
        val startIndex = output.indexOf(start)
        if (startIndex == -1) return null
        val dumpStart = startIndex + start.length
        val endIndex = output.indexOf(end, dumpStart)
        if (endIndex == -1 || endIndex == dumpStart) return null
        return output.substring(dumpStart, endIndex).split('\u0000')
            .filter { it.isNotEmpty() }
            .associate { it.substringBefore('=') to it.substringAfter('=', "") }
    }

    /**
     * Runs [command] and returns its stdout once it exits with code 0. A startup file's background job can hold stdout
     * open after the shell exits, so output is read on its own thread and the read stops at [endMarker] or shortly
     * after the exit. Messages never include the output, which holds the environment's values.
     */
    private fun runForOutput(
        command: List<String>,
        description: String,
        baseEnvironment: Map<String, String>,
        timeout: Duration,
        timeoutCause: String,
        endMarker: String?,
    ): String {
        val process = ProcessBuilder(command)
            .apply { environment().clear(); environment().putAll(baseEnvironment) }
            .redirectInput(File(if (OS.isWindows) "NUL" else "/dev/null"))
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()

        val output = ByteArrayOutputStream()
        val outputEnded = CountDownLatch(1)
        val endBytes = endMarker?.toByteArray()
        thread(isDaemon = true, name = "shell-environment-reader") {
            try {
                val buffer = ByteArray(8192)
                while (true) {
                    val read = process.inputStream.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                    if (endBytes != null && output.toByteArray().containsInLast(read + endBytes.size, endBytes)) break
                }
            } catch (_: IOException) {
                // Closed after the shell exited.
            } finally {
                outputEnded.countDown()
            }
        }

        if (!process.waitFor(timeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)) {
            val descendants = process.toHandle().descendants().toList()
            descendants.forEach { it.destroyForcibly() }
            process.destroyForcibly()
            error("$description didn't finish within $timeout: $timeoutCause. $RECOVERY_ADVICE")
        }
        if (!outputEnded.await(OUTPUT_GRACE.inWholeMilliseconds, TimeUnit.MILLISECONDS)) {
            process.inputStream.close()
        }

        val exitCode = process.exitValue()
        check(exitCode == 0) { "$description exited with code $exitCode. $RECOVERY_ADVICE" }
        return output.toString(Charsets.UTF_8)
    }

    private fun ByteArray.containsInLast(window: Int, marker: ByteArray): Boolean {
        val from = maxOf(0, size - window)
        return (from..size - marker.size).any { i -> marker.indices.all { this[i + it] == marker[it] } }
    }

    override fun getShellEnvironment(): Map<String, String> {
        LOGGER.trace("Detecting environment from shell")
        return readShellEnvironment().also { LOGGER.trace("Detected ${it.size} environment variables from shell") }
    }
}
