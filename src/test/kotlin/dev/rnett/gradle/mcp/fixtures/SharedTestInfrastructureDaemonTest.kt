package dev.rnett.gradle.mcp.fixtures

import dev.rnett.gradle.mcp.fixtures.gradle.testGradleProject
import dev.rnett.gradle.mcp.fixtures.gradle.withTestGradleDefaults
import dev.rnett.gradle.mcp.gradle.BuildManager
import dev.rnett.gradle.mcp.gradle.DefaultGradleProvider
import dev.rnett.gradle.mcp.gradle.GradleInvocationArguments
import dev.rnett.gradle.mcp.gradle.GradleProjectRoot
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class SharedTestInfrastructureDaemonTest {

    @Test
    fun `a daemon outlives the provider that started it`() = runTest(timeout = 300.seconds) {
        testGradleProject {
            buildScript(
                """
                tasks.register("printDaemonPid") {
                    outputs.upToDateWhen { false }
                    doLast {
                        println("[daemon-pid] " + ProcessHandle.current().pid())
                    }
                }
                """.trimIndent()
            )
        }.use { project ->
            val projectRoot = GradleProjectRoot(project.pathString())
            val args = GradleInvocationArguments(additionalArguments = listOf("printDaemonPid")).withTestGradleDefaults()

            suspend fun buildAndReadPid(): Long =
                DefaultGradleProvider(buildManager = BuildManager()).withTestGradleDefaults().use { provider ->
                    val result = provider.runBuild(projectRoot = projectRoot, args = args).awaitFinished()
                    assertEquals<BuildOutcome>(BuildOutcome.Success, result.outcome, result.consoleOutput.toString())
                    val pid = Regex("""\[daemon-pid] (\d+)""").find(result.consoleOutput)?.groupValues?.get(1)
                    assertNotNull(pid, "No daemon PID in the build output:\n${result.consoleOutput}")
                    pid.toLong()
                }

            val firstDaemon = buildAndReadPid()
            // The second build gives the first daemon time to act on a stop request, if it got one.
            buildAndReadPid()

            assertTrue(
                ProcessHandle.of(firstDaemon).map { it.isAlive }.orElse(false),
                "Daemon $firstDaemon stopped after the provider that started it closed"
            )
        }
    }
}
