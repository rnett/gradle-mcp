package dev.rnett.gradle.mcp.utils

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS.LINUX
import org.junit.jupiter.api.condition.OS.WINDOWS
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.io.path.createFile
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class EnvProviderTest {

    @TempDir
    lateinit var home: Path

    @Test
    @Tag("os")
    fun `the system's shell reads back a variable the server was started with`() {
        // Set on every test task in build.gradle.kts; the `=` checks the parser splits on the first one only.
        val env = DefaultEnvProvider.readShellEnvironment()

        assertEquals("shell read value=1", env["GRADLE_MCP_OS_TEST_VAR"])
    }

    @Test
    @Tag("os")
    @EnabledOnOs(WINDOWS)
    fun `on Windows the shell reads a system variable the server was started without`() {
        // Windows keeps OS in the system environment in the registry.
        val withoutOs = DefaultEnvProvider.getInheritedEnvironment().filterKeys { !it.equals("OS", ignoreCase = true) }

        val env = DefaultEnvProvider.readShellEnvironment(withoutOs)

        assertEquals("Windows_NT", env["OS"])
    }

    @Test
    @Tag("os")
    @EnabledOnOs(WINDOWS)
    fun `on Windows a user variable expands against the registry, not the server's stale environment`() {
        // Scratch user variables, removed afterwards; reg.exe writes them without notifying other programs.
        val suffix = UUID.randomUUID().toString().replace("-", "").take(8)
        val target = "GRADLE_MCP_TEST_TARGET_$suffix"
        val reference = "GRADLE_MCP_TEST_REFERENCE_$suffix"
        try {
            reg("add", "HKCU\\Environment", "/v", target, "/t", "REG_SZ", "/d", "fresh", "/f")
            reg("add", "HKCU\\Environment", "/v", reference, "/t", "REG_EXPAND_SZ", "/d", "%$target%\\bin", "/f")

            val env = DefaultEnvProvider.readShellEnvironment(DefaultEnvProvider.getInheritedEnvironment() + (target to "stale"))

            assertEquals("fresh\\bin", env[reference])
        } finally {
            reg("delete", "HKCU\\Environment", "/v", target, "/f")
            reg("delete", "HKCU\\Environment", "/v", reference, "/f")
        }
    }

    private fun reg(vararg args: String) {
        ProcessBuilder(listOf("reg.exe") + args).redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start().waitFor(10, TimeUnit.SECONDS)
    }

    @Test
    @Tag("os")
    @DisabledOnOs(WINDOWS)
    fun `bash reads a bashrc behind Ubuntu's interactive guard, ignoring its banner`() {
        home.resolve(".bash_profile").writeText(". \"\$HOME/.bashrc\"\n")
        home.resolve(".bashrc").writeText(
            """
            case $- in *i*) ;; *) return;; esac
            echo "welcome banner"
            export FROM_BASHRC=yes
            export MULTILINE=${'$'}'first=1\nsecond'
            """.trimIndent()
        )

        val env = DefaultEnvProvider.readShellEnvironment(unixEnvironment("/bin/bash"))

        assertEquals("yes", env["FROM_BASHRC"])
        assertEquals("first=1\nsecond", env["MULTILINE"])
    }

    @Test
    @Tag("os")
    @DisabledOnOs(WINDOWS)
    fun `zsh reads zshrc`() {
        assumeTrue(File("/bin/zsh").canExecute(), "zsh isn't installed")
        home.resolve(".zshrc").writeText("echo \"welcome banner\"\nexport FROM_ZSHRC=yes\n")

        val env = DefaultEnvProvider.readShellEnvironment(unixEnvironment("/bin/zsh"))

        assertEquals("yes", env["FROM_ZSHRC"])
    }

    @Test
    @Tag("os")
    @EnabledOnOs(LINUX) // macOS's ps can't show a session ID
    fun `the shell runs in a session of its own`() {
        // Interactive bash makes itself a process group of its own either way, so only the session tells.
        home.resolve(".bash_profile").writeText(
            "export OWN_SESSION=\$([ \"\$(ps -o sid= -p \$\$ | tr -d ' ')\" = \"\$\$\" ] && echo yes || echo no)\n"
        )

        val env = DefaultEnvProvider.readShellEnvironment(unixEnvironment("/bin/bash"))

        assertEquals("yes", env["OWN_SESSION"])
    }

    @Test
    @Tag("os")
    @DisabledOnOs(WINDOWS)
    fun `a startup file that never finishes times out and its background job is killed`() {
        home.resolve(".bash_profile").writeText("sleep 300 &\necho \$! > \"\$HOME/job.pid\"\nsleep 300\n")

        val failure = assertFailsWith<IllegalStateException> {
            DefaultEnvProvider.readShellEnvironment(unixEnvironment("/bin/bash"), timeout = 2.seconds)
        }

        assertTrue("didn't finish within" in failure.message.orEmpty(), failure.message)
        val job = ProcessHandle.of(home.resolve("job.pid").readText().trim().toLong())
        job.ifPresent { it.onExit().get(10, TimeUnit.SECONDS) }
        assertFalse(job.map { it.isAlive }.orElse(false), "the startup file's background job is still running")
    }

    @Test
    @Tag("os")
    @DisabledOnOs(WINDOWS)
    fun `a background job holding stdout open doesn't hold up the read`() {
        home.resolve(".bash_profile").writeText("sleep 300 &\necho \$! > \"\$HOME/job.pid\"\nexport AFTER_JOB=yes\n")

        try {
            val elapsed = measureTime {
                val env = DefaultEnvProvider.readShellEnvironment(unixEnvironment("/bin/bash"))
                assertEquals("yes", env["AFTER_JOB"])
            }
            assertTrue(elapsed < 10.seconds, "took $elapsed")
        } finally {
            ProcessHandle.of(home.resolve("job.pid").readText().trim().toLong()).ifPresent { it.destroyForcibly() }
        }
    }

    @Test
    @Tag("os")
    @DisabledOnOs(WINDOWS)
    fun `a shell that fails is reported without its output`() {
        home.resolve(".bash_profile").writeText("echo \"secret-looking output\"\nexit 3\n")

        val failure = assertFailsWith<IllegalStateException> {
            DefaultEnvProvider.readShellEnvironment(unixEnvironment("/bin/bash"))
        }

        val message = failure.message.orEmpty()
        assertTrue("exited with code 3" in message, message)
        assertFalse("secret-looking" in message, message)
    }

    @Test
    fun `an unset SHELL fails instead of falling back to sh`() {
        val failure = assertFailsWith<IllegalStateException> { DefaultEnvProvider.loginShell(mapOf("SHELL" to " ")) }

        assertTrue("SHELL is not set" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun `setsid on PATH detaches the shell`() {
        val bin = home.resolve("bin").toFile().apply { mkdirs() }
        val setsid = File(bin, "setsid").apply { createNewFile(); setExecutable(true) }
        val path = listOf(home.resolve("empty").toString(), bin.path).joinToString(File.pathSeparator)

        val command = DefaultEnvProvider.sessionDetachCommand(path, perl = File(home.toFile(), "perl"))

        assertEquals(listOf(setsid.absolutePath), command)
    }

    @Test
    fun `without setsid Perl detaches the shell`() {
        val perl = home.resolve("perl").createFile().toFile().apply { setExecutable(true) }

        val command = DefaultEnvProvider.sessionDetachCommand(home.toString(), perl)

        assertEquals(perl.path, command.first())
        assertEquals("--", command.last())
    }

    @Test
    fun `without setsid or Perl the shell isn't run`() {
        val failure = assertFailsWith<IllegalStateException> {
            DefaultEnvProvider.sessionDetachCommand(home.toString(), File(home.toFile(), "perl"))
        }

        assertTrue("Neither setsid" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun `the environment is read between the markers and split on NULs`() {
        val output = "banner with A=1\nSTART" + "A=x=y\u0000MULTI=line1\nline2\u0000EMPTY=\u0000" + "END logout text"

        val env = DefaultEnvProvider.parseMarkedEnvironment(output, "START", "END")

        assertEquals(mapOf("A" to "x=y", "MULTI" to "line1\nline2", "EMPTY" to ""), env)
    }

    @Test
    fun `output without both markers or with nothing between them has no environment`() {
        assertNull(DefaultEnvProvider.parseMarkedEnvironment("STARTA=1\u0000", "START", "END"))
        assertNull(DefaultEnvProvider.parseMarkedEnvironment("A=1\u0000END", "START", "END"))
        assertNull(DefaultEnvProvider.parseMarkedEnvironment("STARTEND", "START", "END"))
    }

    // The server's PATH, so the shell finds ps, sleep and the detach helper, with a scratch HOME holding the test's
    // startup files.
    private fun unixEnvironment(shell: String): Map<String, String> = mapOf(
        "PATH" to System.getenv("PATH"),
        "HOME" to home.toString(),
        "SHELL" to shell,
    )
}
