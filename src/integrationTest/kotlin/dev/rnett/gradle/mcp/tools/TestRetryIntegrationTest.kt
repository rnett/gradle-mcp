package dev.rnett.gradle.mcp.tools

import dev.rnett.gradle.mcp.TestFixturesBuildConfig
import dev.rnett.gradle.mcp.fixtures.gradle.GradleProjectFixture
import dev.rnett.gradle.mcp.fixtures.gradle.testGradleProject
import dev.rnett.gradle.mcp.fixtures.gradle.withTestGradleDefaults
import dev.rnett.gradle.mcp.fixtures.mcp.BaseMcpServerTest
import dev.rnett.gradle.mcp.gradle.BuildId
import dev.rnett.gradle.mcp.gradle.DefaultGradleProvider
import dev.rnett.gradle.mcp.gradle.GradleProvider
import dev.rnett.gradle.mcp.gradle.build.BuildComponentOutcome
import dev.rnett.gradle.mcp.gradle.build.BuildOutcome
import dev.rnett.gradle.mcp.gradle.build.FinishedBuild
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.koin.core.scope.Scope
import kotlin.io.path.absolutePathString
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * A real build with the test-retry plugin: a retried test is one test with attempts, flaky when it failed and then passed
 * (design/research/test-retries.md has the event shape this relies on).
 */
class TestRetryIntegrationTest : BaseMcpServerTest() {

    private lateinit var project: GradleProjectFixture

    override fun Scope.createProvider(): GradleProvider = DefaultGradleProvider(buildManager = get()).withTestGradleDefaults()

    @BeforeEach
    override fun setup() = runTest {
        project = testGradleProject {
            buildScript(
                """
                plugins {
                    java
                    id("org.gradle.test-retry") version "1.6.6"
                }

                repositories {
                    mavenCentral()
                }

                dependencies {
                    testImplementation("org.junit.jupiter:junit-jupiter:${TestFixturesBuildConfig.JUNIT_JUPITER_VERSION}")
                    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
                }

                tasks.test {
                    useJUnitPlatform()
                    retry {
                        maxRetries = 2
                    }
                    // A test fails on its first run and passes on a retry by leaving a marker; each run starts without them.
                    val markers = layout.buildDirectory.dir("flaky-markers")
                    systemProperty("markers", markers.get().asFile.absolutePath)
                    outputs.upToDateWhen { false }
                    outputs.cacheIf { false }
                    doFirst { markers.get().asFile.deleteRecursively() }
                }
                """.trimIndent()
            )
            file(
                "src/test/java/com/example/RetryTest.java",
                """
                package com.example;

                import org.junit.jupiter.api.Test;
                import org.junit.jupiter.params.ParameterizedTest;
                import org.junit.jupiter.params.provider.ValueSource;
                import java.nio.file.Files;
                import java.nio.file.Path;
                import static org.junit.jupiter.api.Assertions.fail;

                class RetryTest {
                    private static void failFirstTime(String name) throws Exception {
                        Path marker = Path.of(System.getProperty("markers"), name);
                        if (Files.notExists(marker)) {
                            Files.createDirectories(marker.getParent());
                            Files.createFile(marker);
                            fail("first run of " + name + " fails");
                        }
                    }

                    @Test
                    void flaky() throws Exception {
                        failFirstTime("flaky");
                    }

                    @Test
                    void alwaysFails() {
                        fail("always fails");
                    }

                    @ParameterizedTest
                    @ValueSource(ints = {1, 2})
                    void param(int n) throws Exception {
                        if (n == 2) failFirstTime("param-2");
                    }
                }
                """.trimIndent()
            )
        }
        super.setup()
    }

    @AfterEach
    override fun cleanup() = runTest {
        super.cleanup()
        project.close()
    }

    private suspend fun gradle(vararg commandLine: String): Pair<BuildId, String> {
        val text = callText(ToolNames.GRADLE) {
            put("projectRoot", project.path().absolutePathString())
            put("commandLine", buildJsonArray { commandLine.forEach { add(it) } })
        }
        val id = Regex("Gradle MCP Build ID: (\\S+)").find(text)?.groupValues?.get(1) ?: error("No Build ID in:\n$text")
        return BuildId(id) to text
    }

    private suspend fun tests(buildId: BuildId, query: String? = null, outcome: BuildComponentOutcome? = null): String = callText(ToolNames.QUERY_BUILD) {
        put("buildId", buildId.id)
        put("kind", "TESTS")
        query?.let { put("query", it) }
        outcome?.let { put("outcome", it.name) }
    }

    private suspend fun callText(tool: String, arguments: JsonObjectBuilder.() -> Unit): String =
        requireNotNull((server.client.callTool(tool, buildJsonObject(arguments)).content.first() as TextContent).text)

    @Test
    fun `a test that fails then passes on retry is flaky and the build passes`() = runTest(timeout = 5.minutes) {
        val (buildId, summary) = gradle(":test", "--tests", "com.example.RetryTest.flaky")

        assertEquals(BuildOutcome.Success, assertIs<FinishedBuild>(buildManager.getBuild(buildId)).outcome)
        assertContains(summary, "Status: Success")
        assertContains(summary, "Tests:      1")
        assertContains(summary, "  Failed:   0")
        assertContains(summary, "  Flaky:    1")
        assertContains(summary, "  Flaky tests, which failed and also passed when retried:\n  - com.example.RetryTest\n    - flaky()")
    }

    @Test
    fun `a retried build counts each test once and shows each attempt`() = runTest(timeout = 5.minutes) {
        val (buildId, summary) = gradle(":test")

        // alwaysFails fails every attempt, so Gradle fails the build.
        assertIs<BuildOutcome.Failed>(assertIs<FinishedBuild>(buildManager.getBuild(buildId)).outcome)
        assertContains(summary, "Tests:      4")
        assertContains(summary, "  Passed:   1")
        assertContains(summary, "  Failed:   1")
        assertContains(summary, "  Flaky:    2")

        val build = assertIs<FinishedBuild>(buildManager.getBuild(buildId))
        val alwaysFails = build.testResults.tests.single { it.testName == "alwaysFails()" }
        assertEquals(listOf(BuildComponentOutcome.FAILED, BuildComponentOutcome.FAILED, BuildComponentOutcome.FAILED), alwaysFails.attempts.map { it.status })
        assertEquals(listOf(1, 2, 3), alwaysFails.attempts.map { it.attempt })
        // The plugin reruns every invocation of a parameterized method, so the one that passed twice isn't flaky.
        val passingInvocation = build.testResults.tests.single { it.testName == "param(int)[1]" }
        assertEquals(BuildComponentOutcome.SUCCESS, passingInvocation.status)
        assertEquals(2, passingInvocation.attempts.size)

        val flaky = tests(buildId, outcome = BuildComponentOutcome.FLAKY)
        assertContains(flaky, "Total matching results: 2")
        assertContains(flaky, "com.example.RetryTest.flaky() | FLAKY")
        assertContains(flaky, "com.example.RetryTest.param(int)[2] | FLAKY")

        val failed = tests(buildId, outcome = BuildComponentOutcome.FAILED)
        assertContains(failed, "Total matching results: 1")
        assertContains(failed, "com.example.RetryTest.alwaysFails() | FAILED")

        val opened = tests(buildId, query = "com.example.RetryTest.flaky()")
        assertContains(opened, "com.example.RetryTest.flaky() - FLAKY")
        assertContains(opened, "over 2 attempts")
        assertTrue(Regex("  Attempt 1: FAILED \\| [^|]+ \\| .*first run of flaky fails").containsMatchIn(opened), opened)
        assertContains(opened, "  Attempt 2: SUCCESS")
        val firstAttempt = opened.indexOf("--- Attempt 1 of 2: FAILED ---")
        val secondAttempt = opened.indexOf("--- Attempt 2 of 2: SUCCESS ---")
        assertTrue(firstAttempt in 0..<secondAttempt, opened)
        assertTrue(opened.indexOf("first run of flaky fails", firstAttempt) in firstAttempt..secondAttempt, opened)

        // A flaky test's failure isn't one of the build's failures.
        val failureMessages = build.allFailures.values.mapNotNull { it.message }
        assertTrue(failureMessages.any { "always fails" in it }, failureMessages.toString())
        assertFalse(failureMessages.any { "first run of" in it }, failureMessages.toString())
    }
}
