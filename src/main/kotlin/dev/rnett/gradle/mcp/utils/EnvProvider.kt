package dev.rnett.gradle.mcp.utils

import org.slf4j.LoggerFactory
import java.io.BufferedReader
import java.io.InputStreamReader

interface EnvProvider {
    fun getShellEnvironment(): Map<String, String>
    fun getInheritedEnvironment(): Map<String, String> = System.getenv()
}

object DefaultEnvProvider : EnvProvider {
    private val LOGGER = LoggerFactory.getLogger(DefaultEnvProvider::class.java)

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

    /** Runs the system's shell and parses the environment it prints; throws when the command fails. */
    internal fun readShellEnvironment(): Map<String, String> {
        val command = if (OS.isWindows) {
            listOf("cmd.exe", "/c", "set")
        } else {
            val shell = System.getenv("SHELL") ?: "sh"
            listOf(shell, "-c", "env")
        }

        val process = ProcessBuilder(command)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()

        val output = BufferedReader(InputStreamReader(process.inputStream)).use { it.readText() }
        val exitCode = process.waitFor()
        check(exitCode == 0) { "${command.first()} exited with code $exitCode" }
        return parseEnvironment(output)
    }

    override fun getShellEnvironment(): Map<String, String> {
        LOGGER.trace("Detecting environment from shell")
        return try {
            readShellEnvironment().also { LOGGER.trace("Detected ${it.size} environment variables from shell") }
        } catch (e: Exception) {
            LOGGER.warn("Failed to detect environment from shell: ${e.message}. Falling back to inherited environment.")
            getInheritedEnvironment()
        }
    }
}