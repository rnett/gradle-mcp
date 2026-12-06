package dev.rnett.gradle.mcp

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.ThrowableProxyUtil
import ch.qos.logback.core.read.ListAppender
import dev.rnett.gradle.mcp.dependencies.DefaultGradleDependencyService
import dev.rnett.gradle.mcp.dependencies.GradleDependencyService
import dev.rnett.gradle.mcp.fixtures.gradle.testGradleProject
import dev.rnett.gradle.mcp.fixtures.gradle.withTestGradleDefaults
import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import dev.rnett.gradle.mcp.gradle.BuildManager
import dev.rnett.gradle.mcp.gradle.DefaultGradleProvider
import dev.rnett.gradle.mcp.gradle.GradleConnectionService
import dev.rnett.gradle.mcp.gradle.GradleProvider
import dev.rnett.gradle.mcp.gradle.build.BuildExecutionService
import dev.rnett.gradle.mcp.tools.ToolNames
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.koin.core.module.Module
import org.koin.core.scope.Scope
import org.koin.dsl.module
import org.slf4j.LoggerFactory
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Checks the invariant that the log never holds where secrets sit: every event the server logs at INFO and above, while builds,
 * a REPL session, a failing dependency report and a failing tool call handle sentinel values, is free of those values.
 */
class LogSecretsIntegrationTest : BaseMcpServerTest() {

    private companion object {
        const val SENTINEL = "GMCP-LOG-SENTINEL"
    }

    private val appender = ListAppender<ILoggingEvent>()
    private val rootLogger = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger

    private val project = testGradleProject {
        buildScript(
            """
            plugins {
                kotlin("jvm") version "${TestFixturesBuildConfig.KOTLIN_VERSION}"
            }

            repositories {
                mavenCentral()
            }

            tasks.register("printSecrets") {
                val prop = providers.gradleProperty("secretProp")
                val env = providers.environmentVariable("SECRET_BUILD_ENV")
                val sys = providers.systemProperty("secret.sys")
                doLast {
                    println("prop=" + prop.orNull + " env=" + env.orNull + " sys=" + sys.orNull + " jvm=" + System.getProperty("secret.jvm"))
                    System.err.println("prop=" + prop.orNull + " env=" + env.orNull)
                }
            }
            """.trimIndent()
        )
        file("src/main/kotlin/com/example/Hello.kt", "package com.example\n\nfun greet() = \"Hello\"\n")
    }

    private val failingProject = testGradleProject {
        buildScript(
            """
            println("$SENTINEL-dependency-report")
            throw GradleException("This build fails on purpose")
            """.trimIndent()
        )
    }

    override fun Scope.createProvider(): GradleProvider = DefaultGradleProvider(
        connectionService = get<GradleConnectionService>(),
        executionService = get<BuildExecutionService>(),
        buildManager = get<BuildManager>()
    ).withTestGradleDefaults()

    override fun createTestModules(): List<Module> = super.createTestModules() + module {
        single<GradleDependencyService> { DefaultGradleDependencyService(get()) }
    }

    @BeforeEach
    override fun setup() {
        appender.start()
        rootLogger.addAppender(appender)
        super.setup()
    }

    @AfterEach
    override fun cleanup() {
        super.cleanup()
        rootLogger.detachAppender(appender)
        appender.stop()
    }

    private suspend fun call(tool: String, arguments: JsonObject): CallToolResult =
        server.client.callTool(CallToolRequest(CallToolRequestParams(name = tool, arguments = arguments)))

    private fun CallToolResult.text() = content.filterIsInstance<TextContent>().joinToString("\n") { it.text.orEmpty() }

    @Test
    fun `the log holds no environment, arguments, output or snippet values`() = runTest(timeout = 15.minutes) {
        val build = call(ToolNames.GRADLE, buildJsonObject {
            put("projectRoot", project.pathString())
            putJsonArray("commandLine") {
                add("printSecrets")
                add("-PsecretProp=$SENTINEL-property")
            }
            putJsonObject("invocationArguments") {
                putJsonObject("additionalEnvVars") { put("SECRET_BUILD_ENV", "$SENTINEL-build-env") }
                putJsonObject("additionalSystemProps") { put("secret.sys", "$SENTINEL-system-prop") }
                putJsonArray("additionalJvmArgs") { add("-Dsecret.jvm=$SENTINEL-jvm-arg") }
            }
        })
        assertFalse(build.isError == true, "The build should succeed: ${build.text()}")

        val start = call(ToolNames.REPL, buildJsonObject {
            put("command", "start")
            put("projectRoot", project.pathString())
            put("projectPath", ":")
            put("sourceSet", "main")
            putJsonObject("env") { put("SECRET_REPL_ENV", "$SENTINEL-repl-env") }
        })
        val startText = start.text()
        assertTrue(startText.startsWith("REPL session started with ID: "), "Expected the REPL to start, but got: $startText")
        val sessionId = startText.lineSequence().first().substringAfter("ID: ")

        val run = call(ToolNames.REPL, buildJsonObject {
            put("command", "run")
            put("sessionId", sessionId)
            put(
                "code",
                """
                val unused = "$SENTINEL-code"
                println("$SENTINEL-snippet-stdout")
                responder.markdown("$SENTINEL-markdown")
                responder.html("<b>$SENTINEL-html</b>")
                "$SENTINEL-value"
                """.trimIndent()
            )
        })
        assertTrue(run.text().contains("$SENTINEL-value"), "The snippet should return its value: ${run.text()}")
        call(ToolNames.REPL, buildJsonObject {
            put("command", "stop")
            put("sessionId", sessionId)
        })

        val report = call(ToolNames.INSPECT_DEPENDENCIES, buildJsonObject {
            put("projectRoot", failingProject.pathString())
        })
        assertTrue(report.isError == true, "The dependency report should fail: ${report.text()}")

        val badCall = call(ToolNames.REPL, buildJsonObject {
            put("command", "not-a-command")
            put("code", "$SENTINEL-bad-call")
        })
        assertTrue(badCall.isError == true, "The call should fail: ${badCall.text()}")

        val logged = synchronized(appender) { appender.list.toList() }
            .filter { it.level.isGreaterOrEqual(Level.INFO) }
            .map { event ->
                buildString {
                    append(event.level).append(' ').append(event.loggerName).append(" - ").append(event.formattedMessage)
                    event.keyValuePairs?.forEach { append(' ').append(it.key).append('=').append(it.value) }
                    event.throwableProxy?.let { append('\n').append(ThrowableProxyUtil.asString(it)) }
                }
            }

        val leaks = logged.filter { SENTINEL in it }
        assertTrue(leaks.isEmpty(), "The log holds sentinel values:\n${leaks.joinToString("\n\n")}")

        fun assertLogged(description: String, predicate: (String) -> Boolean) =
            assertTrue(logged.any(predicate), "Expected $description in the log:\n${logged.joinToString("\n")}")

        assertLogged("the gradle call's start line with its argument names") {
            "Executing tool call gradle" in it && "commandLine" in it && "invocationArguments" in it
        }
        assertLogged("the gradle call's finish line") { "Finished tool call gradle" in it && "invocationArguments" in it }
        assertLogged("the failed call's error line with its argument names") {
            "Error while executing tool call ${ToolNames.REPL}" in it && "code" in it
        }
        assertLogged("the build-start line") { "Starting Gradle build (buildId=" in it }
        assertLogged("the build's environment variable names") { "Setting environment variables for build" in it && "SECRET_BUILD_ENV" in it }
        assertLogged("the REPL-start line with the session's variable names") { "Starting REPL worker for session" in it && "SECRET_REPL_ENV" in it }
    }
}
