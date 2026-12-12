package dev.rnett.gradle.mcp.tools.dependencies

import dev.rnett.gradle.mcp.dependencies.DependencyFilterMatcher
import dev.rnett.gradle.mcp.dependencies.filterDependencyTree
import dev.rnett.gradle.mcp.dependencies.model.GradleConfigurationDependencies
import dev.rnett.gradle.mcp.dependencies.model.GradleDependency
import dev.rnett.gradle.mcp.dependencies.model.GradleDependencyReport
import dev.rnett.gradle.mcp.dependencies.model.GradleProjectDependencies
import dev.rnett.gradle.mcp.tools.MAX_TEXT_PAGE_BYTES
import dev.rnett.gradle.mcp.tools.PAGE_SIZE_NOTE
import dev.rnett.gradle.mcp.tools.PaginationInput
import dev.rnett.gradle.mcp.tools.utf8Size
import io.mockk.mockk
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pure unit tests for [GradleDependencyTools] formatting logic.
 * These tests call formatting methods directly and do not require the MCP server infrastructure.
 *
 * Note: [GradleDependencyTools.formatDependencyReport] and [GradleDependencyTools.formatUpdatesSummary]
 * exercise the Kotlin renderer only. The init-script logic that populates [GradleDependency.updatesChecked]
 * is verified via integration tests that run against a real Gradle project.
 */
class GradleDependencyFormatterTest {

    private lateinit var tools: GradleDependencyTools

    @BeforeEach
    fun setup() {
        // No server infrastructure needed — these tests exercise pure formatting logic.
        // relaxed = true because the service is never called by formatting methods.
        tools = GradleDependencyTools(mockk(relaxed = true))
    }

    @Test
    fun `formatUpdatesSummary deduplicates same dep across multiple configurations`() {
        val report = GradleDependencyReport(
            projects = listOf(
                GradleProjectDependencies(
                    path = ":app",
                    sourceSets = emptyList(),
                    repositories = emptyList(),
                    configurations = listOf(
                        GradleConfigurationDependencies(
                            name = "compileClasspath",
                            description = null,
                            isResolvable = true,
                            dependencies = listOf(
                                GradleDependency(
                                    id = "com.example:lib:1.0",
                                    group = "com.example",
                                    name = "lib",
                                    version = "1.0",
                                    latestVersion = "2.0"
                                )
                            )
                        ),
                        GradleConfigurationDependencies(
                            name = "testCompileClasspath",
                            description = null,
                            isResolvable = true,
                            dependencies = listOf(
                                GradleDependency(
                                    id = "com.example:lib:1.0",
                                    group = "com.example",
                                    name = "lib",
                                    version = "1.0",
                                    latestVersion = "2.0"
                                )
                            )
                        )
                    )
                )
            )
        )

        val result = tools.formatUpdatesSummary(report, PaginationInput.DEFAULT_ITEMS)

        // Same dep in multiple configs should appear only once (deduplication).
        // New format: "- group:artifact: current → latest" (no version in key).
        assertEquals(
            1, result.lines().count { it.startsWith("- com.example:lib: ") },
            "Dep should appear exactly once (deduplicated). Output:\n$result"
        )
        // Version must NOT appear a second time before the colon separator (old format was group:artifact:version:).
        assertFalse(
            result.contains("com.example:lib:1.0:"),
            "Version should not appear in the dep key. Output:\n$result"
        )
        // Project path should appear exactly once in the "Found in:" section.
        assertEquals(1, result.lines().count { it.trim() == "- :app" })
        assertFalse(result.contains("Configurations"), "Should not show configuration column")
        assertFalse(result.contains("Source Sets"), "Should not show source sets column")
    }

    @Test
    fun `formatUpdatesSummary returns no updates message when all deps are current`() {
        val report = GradleDependencyReport(
            projects = listOf(
                GradleProjectDependencies(
                    path = ":",
                    sourceSets = emptyList(),
                    repositories = emptyList(),
                    configurations = listOf(
                        GradleConfigurationDependencies(
                            name = "compileClasspath",
                            description = null,
                            isResolvable = true,
                            dependencies = listOf(
                                GradleDependency(
                                    id = "com.example:lib:1.0",
                                    group = "com.example",
                                    name = "lib",
                                    version = "1.0",
                                    latestVersion = "1.0", // same as current — no update
                                    updatesChecked = true
                                )
                            )
                        )
                    )
                )
            )
        )

        val result = tools.formatUpdatesSummary(report, PaginationInput.DEFAULT_ITEMS)
        assertEquals("No dependency updates found.", result)
    }

    @Test
    fun `formatUpdatesSummary returns no updates message when report has no projects`() {
        val result = tools.formatUpdatesSummary(GradleDependencyReport(emptyList()), PaginationInput.DEFAULT_ITEMS)
        assertEquals("No dependency updates found.", result)
    }

    @Test
    fun `formatUpdatesSummary output uses group-artifact format without version in key`() {
        val report = GradleDependencyReport(
            projects = listOf(
                GradleProjectDependencies(
                    path = ":",
                    sourceSets = emptyList(),
                    repositories = emptyList(),
                    configurations = listOf(
                        GradleConfigurationDependencies(
                            name = "compileClasspath",
                            description = null,
                            isResolvable = true,
                            dependencies = listOf(
                                GradleDependency(
                                    id = "org.slf4j:slf4j-api:1.7.30",
                                    group = "org.slf4j",
                                    name = "slf4j-api",
                                    version = "1.7.30",
                                    latestVersion = "2.0.0"
                                )
                            )
                        )
                    )
                )
            )
        )

        val result = tools.formatUpdatesSummary(report, PaginationInput.DEFAULT_ITEMS)
        // Key should be group:artifact (no version), then ": current → latest" with Unicode arrow.
        assertTrue(
            result.contains("- org.slf4j:slf4j-api: 1.7.30 → 2.0.0"),
            "Expected group:artifact format with Unicode arrow. Output:\n$result"
        )
        // The version must NOT appear embedded in the key before the separator colon.
        assertFalse(
            result.contains("org.slf4j:slf4j-api:1.7.30:"),
            "Version should not appear in the dep key. Output:\n$result"
        )
    }

    private fun updatesReport(vararg dependencies: GradleDependency) = GradleDependencyReport(
        projects = listOf(
            GradleProjectDependencies(
                path = ":app",
                sourceSets = emptyList(),
                repositories = emptyList(),
                configurations = listOf(
                    GradleConfigurationDependencies(
                        name = "compileClasspath",
                        description = null,
                        isResolvable = true,
                        dependencies = dependencies.toList()
                    )
                )
            )
        )
    )

    @Test
    fun `formatUpdatesSummary lists a dependency whose check failed as skipped`() {
        val failed = GradleDependency(id = "com.example:failed:1.0", group = "com.example", name = "failed", version = "1.0", updatesChecked = false)
        val current = GradleDependency(id = "com.example:current:1.0", group = "com.example", name = "current", version = "1.0", latestVersion = "1.0", updatesChecked = true)
        val outdated = GradleDependency(id = "com.example:outdated:1.0", group = "com.example", name = "outdated", version = "1.0", latestVersion = "2.0", updatesChecked = true)

        val mixed = tools.formatUpdatesSummary(updatesReport(failed, current, outdated), PaginationInput.DEFAULT_ITEMS)
        assertTrue(
            mixed.startsWith(
                """
                |Available Dependency Updates:
                |- com.example:failed: 1.0 [UPDATE CHECK SKIPPED]
                |  Found in:
                |    - :app
                |- com.example:outdated: 1.0 → 2.0
                |  Found in:
                |    - :app
                """.trimMargin()
            ),
            "Output:\n$mixed"
        )
        assertFalse(mixed.contains("com.example:current"), "A dependency that is up to date stays out. Output:\n$mixed")

        val onlyFailed = tools.formatUpdatesSummary(updatesReport(failed, current), PaginationInput.DEFAULT_ITEMS)
        assertTrue(
            onlyFailed.startsWith("No dependency updates found.\n- com.example:failed: 1.0 [UPDATE CHECK SKIPPED]"),
            "A failed check must be listed even when nothing can move. Output:\n$onlyFailed"
        )
    }

    @Test
    fun `formatDependencyReport shows UPDATE CHECK SKIPPED only for genuine failures`() {
        val report = GradleDependencyReport(
            projects = listOf(
                GradleProjectDependencies(
                    path = ":",
                    sourceSets = emptyList(),
                    repositories = emptyList(),
                    configurations = listOf(
                        GradleConfigurationDependencies(
                            name = "compileClasspath",
                            description = null,
                            isResolvable = true,
                            dependencies = listOf(
                                // Genuine failure: was in scope but check failed
                                GradleDependency(
                                    id = "com.example:failed:1.0",
                                    group = "com.example",
                                    name = "failed",
                                    version = "1.0",
                                    updatesChecked = false
                                ),
                                // Intentionally excluded or check succeeded (set by init script)
                                GradleDependency(
                                    id = "com.example:ok:1.0",
                                    group = "com.example",
                                    name = "ok",
                                    version = "1.0",
                                    updatesChecked = true
                                )
                            )
                        )
                    )
                )
            )
        )

        val result = tools.formatDependencyReport(report, PaginationInput.DEFAULT_ITEMS, checkUpdatesEnabled = true)

        assertTrue(
            result.contains("failed:1.0 [UPDATE CHECK SKIPPED]"),
            "Genuine failure should show annotation. Output:\n$result"
        )
        assertFalse(
            result.contains("ok:1.0 [UPDATE CHECK SKIPPED]"),
            "Non-failure should NOT show annotation. Output:\n$result"
        )
        assertTrue(
            result.contains("com.example:ok:1.0"),
            "Non-failure dep should still appear. Output:\n$result"
        )
    }

    @Test
    fun `formatDependencyReport does not show UPDATE CHECK SKIPPED when checks are disabled`() {
        val report = GradleDependencyReport(
            projects = listOf(
                GradleProjectDependencies(
                    path = ":",
                    sourceSets = emptyList(),
                    repositories = emptyList(),
                    configurations = listOf(
                        GradleConfigurationDependencies(
                            name = "compileClasspath",
                            description = null,
                            isResolvable = true,
                            dependencies = listOf(
                                GradleDependency(
                                    id = "com.example:lib:1.0",
                                    group = "com.example",
                                    name = "lib",
                                    version = "1.0",
                                    updatesChecked = false // would annotate if checkUpdatesEnabled=true
                                )
                            )
                        )
                    )
                )
            )
        )

        // With checkUpdatesEnabled=false the annotation must never appear regardless of updatesChecked.
        val result = tools.formatDependencyReport(report, PaginationInput.DEFAULT_ITEMS, checkUpdatesEnabled = false)
        assertFalse(
            result.contains("[UPDATE CHECK SKIPPED]"),
            "No annotations when checks are disabled. Output:\n$result"
        )
    }

    @Test
    fun `formatDependencyReport does not annotate dep with updatesChecked=true even when checks enabled`() {
        // This models the init-script behaviour: transitive deps excluded from scope (onlyDirect=true)
        // have updatesChecked=true set by isUpdateCheckComplete, so they are never annotated.
        val report = GradleDependencyReport(
            projects = listOf(
                GradleProjectDependencies(
                    path = ":",
                    sourceSets = emptyList(),
                    repositories = emptyList(),
                    configurations = listOf(
                        GradleConfigurationDependencies(
                            name = "compileClasspath",
                            description = null,
                            isResolvable = true,
                            dependencies = listOf(
                                GradleDependency(
                                    id = "com.example:transitive:1.0",
                                    group = "com.example",
                                    name = "transitive",
                                    version = "1.0",
                                    // updatesChecked=true means "excluded from scope or succeeded" —
                                    // set by the init script for deps intentionally out of scope.
                                    updatesChecked = true
                                )
                            )
                        )
                    )
                )
            )
        )

        val result = tools.formatDependencyReport(report, PaginationInput.DEFAULT_ITEMS, checkUpdatesEnabled = true)
        assertFalse(
            result.contains("[UPDATE CHECK SKIPPED]"),
            "Out-of-scope dep must NOT show annotation. Output:\n$result"
        )
    }

    @Test
    fun `formatDependencyReport shows UPDATE CHECK SKIPPED for transitive dep with genuine failure when onlyDirect=false`() {
        // When onlyDirect=false, transitive deps are present in the model and subject to update checking.
        // A transitive dep whose check genuinely failed (updatesChecked=false) must show the annotation.
        val transitiveChild = GradleDependency(
            id = "com.example:transitive:1.0",
            group = "com.example",
            name = "transitive",
            version = "1.0",
            updatesChecked = false // genuine failure at the transitive level
        )
        val report = GradleDependencyReport(
            projects = listOf(
                GradleProjectDependencies(
                    path = ":",
                    sourceSets = emptyList(),
                    repositories = emptyList(),
                    configurations = listOf(
                        GradleConfigurationDependencies(
                            name = "compileClasspath",
                            description = null,
                            isResolvable = true,
                            dependencies = listOf(
                                GradleDependency(
                                    id = "com.example:direct:1.0",
                                    group = "com.example",
                                    name = "direct",
                                    version = "1.0",
                                    updatesChecked = true,
                                    children = listOf(transitiveChild)
                                )
                            )
                        )
                    )
                )
            )
        )

        val result = tools.formatDependencyReport(report, PaginationInput.DEFAULT_ITEMS, checkUpdatesEnabled = true)
        assertTrue(
            result.contains("transitive:1.0 [UPDATE CHECK SKIPPED]"),
            "Transitive dep with genuine failure must show annotation when onlyDirect=false. Output:\n$result"
        )
        assertFalse(
            result.contains("direct:1.0 [UPDATE CHECK SKIPPED]"),
            "Direct dep with updatesChecked=true must NOT show annotation. Output:\n$result"
        )
    }

    @Test
    fun `formatDependencyReport does not annotate dep excluded by dependency filter`() {
        // Deps excluded by a dependency filter have updatesChecked=true set by the init script
        // (they were not in scope, so isUpdateCheckComplete returns true for them).
        // This test verifies the Kotlin renderer correctly suppresses the annotation for such deps.
        val report = GradleDependencyReport(
            projects = listOf(
                GradleProjectDependencies(
                    path = ":",
                    sourceSets = emptyList(),
                    repositories = emptyList(),
                    configurations = listOf(
                        GradleConfigurationDependencies(
                            name = "compileClasspath",
                            description = null,
                            isResolvable = true,
                            dependencies = listOf(
                                // Matches filter — check genuinely failed
                                GradleDependency(
                                    id = "com.example:targeted:1.0",
                                    group = "com.example",
                                    name = "targeted",
                                    version = "1.0",
                                    updatesChecked = false
                                ),
                                // Does NOT match filter — init script sets updatesChecked=true
                                GradleDependency(
                                    id = "com.example:excluded:1.0",
                                    group = "com.example",
                                    name = "excluded",
                                    version = "1.0",
                                    updatesChecked = true
                                )
                            )
                        )
                    )
                )
            )
        )

        val result = tools.formatDependencyReport(report, PaginationInput.DEFAULT_ITEMS, checkUpdatesEnabled = true)
        assertTrue(
            result.contains("targeted:1.0 [UPDATE CHECK SKIPPED]"),
            "In-scope dep with failed check must show annotation. Output:\n$result"
        )
        assertFalse(
            result.contains("excluded:1.0 [UPDATE CHECK SKIPPED]"),
            "Filter-excluded dep must NOT show annotation. Output:\n$result"
        )
    }

    private val multiLineReason = "Locking failed for C:\\Users\\example\\gradle.lockfile:\nline two\n> nested cause"

    private fun reportWithUnresolvedConfiguration(latestVersion: String) = GradleDependencyReport(
        projects = listOf(
            GradleProjectDependencies(
                path = ":app",
                sourceSets = emptyList(),
                repositories = emptyList(),
                configurations = listOf(
                    GradleConfigurationDependencies(
                        name = "compileClasspath",
                        description = null,
                        isResolvable = true,
                        dependencies = listOf(
                            GradleDependency(id = "com.example:lib:1.0", group = "com.example", name = "lib", version = "1.0", latestVersion = latestVersion, updatesChecked = true)
                        )
                    ),
                    GradleConfigurationDependencies(
                        name = "locked",
                        description = null,
                        isResolvable = true,
                        extendsFrom = listOf("implementation"),
                        dependencies = emptyList(),
                        resolutionFailure = multiLineReason
                    ),
                    GradleConfigurationDependencies(
                        name = "jvmMainApiDependenciesMetadata",
                        description = null,
                        isResolvable = true,
                        dependencies = emptyList(),
                        isInternal = true,
                        resolutionFailure = "hidden internal failure"
                    )
                )
            )
        )
    )

    @Test
    fun `formatDependencyReport shows a configuration that couldn't be resolved with every line of its reason`() {
        val result = tools.formatDependencyReport(reportWithUnresolvedConfiguration("1.0"), PaginationInput.DEFAULT_ITEMS)

        assertTrue(
            result.contains(
                """
                |  Configuration: locked
                |    Extends from: implementation
                |    Couldn't be resolved: Locking failed for C:\Users\example\gradle.lockfile:
                |      line two
                |      > nested cause
                """.trimMargin()
            ),
            "The failed configuration should show its whole reason in place of its dependencies. Output:\n$result"
        )
        assertFalse(result.contains("(no dependencies)"), "A failed configuration must not read as empty. Output:\n$result")
        assertTrue(result.contains("- com.example:lib:1.0"), "Other configurations keep their dependencies. Output:\n$result")
        assertFalse(result.contains("hidden internal failure"), "Internal configurations stay hidden. Output:\n$result")
    }

    @Test
    fun `formatDependencyReport shows an unresolved dependency with every line of its reason under it`() {
        val report = GradleDependencyReport(
            projects = listOf(
                GradleProjectDependencies(
                    path = ":app",
                    sourceSets = emptyList(),
                    repositories = emptyList(),
                    configurations = listOf(
                        GradleConfigurationDependencies(
                            name = "compileClasspath",
                            description = null,
                            isResolvable = true,
                            dependencies = listOf(
                                GradleDependency(
                                    id = "UNRESOLVED:com.example:missing:1.0",
                                    group = "com.example",
                                    name = "missing",
                                    version = "1.0",
                                    isDirect = true,
                                    reason = "Could not resolve com.example:missing:1.0.\n> Could not GET 'https://repo.example.com/missing-1.0.pom'.\n  > Received status code 401 from server: Unauthorized"
                                ),
                                GradleDependency(id = "com.example:lib:1.0", group = "com.example", name = "lib", version = "1.0", isDirect = true)
                            )
                        )
                    )
                )
            )
        )

        val result = tools.formatDependencyReport(report, PaginationInput.DEFAULT_ITEMS)

        assertTrue(
            result.contains(
                """
                |    - UNRESOLVED:com.example:missing:1.0 (Could not resolve com.example:missing:1.0.)
                |        > Could not GET 'https://repo.example.com/missing-1.0.pom'.
                |          > Received status code 401 from server: Unauthorized
                |    - com.example:lib:1.0
                """.trimMargin()
            ),
            "The reason's further lines should follow under the dependency. Output:\n$result"
        )
    }

    @Test
    fun `formatUpdatesSummary names each configuration that couldn't be resolved as not checked`() {
        val expectedNotChecked = """
            |Not checked: :app:locked couldn't be resolved: Locking failed for C:\Users\example\gradle.lockfile:
            |  line two
            |  > nested cause
        """.trimMargin()

        val withUpdates = tools.formatUpdatesSummary(reportWithUnresolvedConfiguration("2.0"), PaginationInput.DEFAULT_ITEMS)
        assertTrue(withUpdates.startsWith("Available Dependency Updates:\n$expectedNotChecked\n"), "Output:\n$withUpdates")
        assertTrue(withUpdates.contains("- com.example:lib: 1.0 → 2.0"), "Output:\n$withUpdates")

        val withoutUpdates = tools.formatUpdatesSummary(reportWithUnresolvedConfiguration("1.0"), PaginationInput.DEFAULT_ITEMS)
        assertEquals("No dependency updates found.\n$expectedNotChecked", withoutUpdates)
    }

    private fun skipped(name: String) =
        GradleDependency(id = "com.example:$name:1.0", group = "com.example", name = name, version = "1.0", updatesChecked = false)

    private fun reportWithFailedChecks(failures: Map<String, String>, vararg dependencies: GradleDependency): GradleDependencyReport {
        val report = updatesReport(*dependencies)
        return report.copy(projects = report.projects.map { it.copy(updateCheckFailures = failures) })
    }

    /** A repository's 401 as Gradle 9.8 and later give it, the status code on its own line. */
    private fun unauthorized(name: String, host: String = "repo.example.com") = """
        |Could not resolve com.example:$name:+.
        |> Failed to list versions for com.example:$name.
        |  > Unable to load Maven meta-data from https://$host/maven2/com/example/$name/maven-metadata.xml.
        |    > Could not GET 'https://$host/maven2/com/example/$name/maven-metadata.xml'.
        |      > Received status code 401 from server: Unauthorized
    """.trimMargin()

    /** A repository's 401 as Gradle before 9.8 gives it, the URL in the line with the status code. */
    private fun unauthorizedBefore98(name: String) = """
        |Could not resolve com.example:$name:+.
        |> Failed to list versions for com.example:$name.
        |  > Unable to load Maven meta-data from https://repo.example.com/maven2/com/example/$name/maven-metadata.xml.
        |    > Could not GET 'https://repo.example.com/maven2/com/example/$name/maven-metadata.xml'. Received status code 401 from server: Unauthorized
    """.trimMargin()

    private fun notFound(name: String) = """
        |Could not find any matches for com.example:$name:+ as no versions of com.example:$name are available.
        |Searched in the following locations:
        |  - https://repo.example.com/maven2/com/example/$name/maven-metadata.xml
    """.trimMargin()

    private fun disabled(name: String) = """
        |Could not resolve com.example:$name:+.
        |> Repository MavenRepo is disabled due to earlier error below:
    """.trimMargin()

    /** A disabled repository's note as Gradle before 8.8 gives it. */
    private fun disabledBefore88(name: String) = """
        |Could not resolve com.example:$name:+.
        |> Skipped due to earlier error
    """.trimMargin()

    private fun block(count: Int, vararg reasons: String) = buildString {
        append("Update checks failed for $count ${if (count == 1) "dependency" else "dependencies"}. Gradle's reasons:")
        reasons.forEach { reason -> reason.lines().forEach { append("\n  $it") } }
    }

    @Test
    fun `failed checks one repository turned down give its reason once, in either Gradle's shape`() {
        listOf<(String) -> String>({ unauthorized(it) }, { unauthorizedBefore98(it) }).forEach { reasonOf ->
            val report = reportWithFailedChecks(
                listOf("a", "b", "c").associate { "com.example:$it" to reasonOf(it) },
                skipped("a"), skipped("b"), skipped("c")
            )

            val result = tools.formatUpdatesSummary(report, PaginationInput.DEFAULT_ITEMS)

            assertTrue(result.startsWith("No dependency updates found.\n${block(3, reasonOf("a"))}\n- com.example:a: 1.0 [UPDATE CHECK SKIPPED]"), "Output:\n$result")
        }
    }

    @Test
    fun `failed checks for modules no repository has give one reason`() {
        val report = reportWithFailedChecks(
            mapOf("com.example:a" to notFound("a"), "com.example:b" to notFound("b")),
            skipped("a"), skipped("b")
        )

        val result = tools.formatUpdatesSummary(report, PaginationInput.DEFAULT_ITEMS)

        assertTrue(result.contains(block(2, notFound("a")) + "\n- com.example:a"), "Output:\n$result")
    }

    @Test
    fun `failed checks turned down by two repositories give two reasons`() {
        val report = reportWithFailedChecks(
            mapOf("com.example:a" to unauthorized("a"), "com.example:b" to unauthorized("b", "other.example.com")),
            skipped("a"), skipped("b")
        )

        val result = tools.formatUpdatesSummary(report, PaginationInput.DEFAULT_ITEMS)

        assertTrue(result.contains(block(2, unauthorized("a"), unauthorized("b", "other.example.com")) + "\n- com.example:a"), "Output:\n$result")
    }

    @Test
    fun `a repository Gradle disabled gives its real error and the disabled line`() {
        val report = reportWithFailedChecks(
            mapOf("com.example:a" to unauthorized("a"), "com.example:b" to disabled("b"), "com.example:c" to disabled("c")),
            skipped("a"), skipped("b"), skipped("c")
        )

        val result = tools.formatUpdatesSummary(report, PaginationInput.DEFAULT_ITEMS)

        assertTrue(result.contains(block(3, unauthorized("a"), disabled("b")) + "\n- com.example:a"), "Output:\n$result")
    }

    @Test
    fun `the reasons for failed checks are on every page of the updates-only list`() {
        val report = reportWithFailedChecks(
            mapOf("com.example:a" to notFound("a"), "com.example:b" to notFound("b")),
            skipped("a"), skipped("b")
        )
        val expected = block(2, notFound("a"))

        val first = tools.formatUpdatesSummary(report, PaginationInput(offset = 0, limit = 1))
        val second = tools.formatUpdatesSummary(report, PaginationInput(offset = 1, limit = 1))

        assertTrue(first.contains("$expected\n- com.example:a:"), "Output:\n$first")
        assertTrue(second.contains("$expected\n- com.example:b:"), "Output:\n$second")
    }

    @Test
    fun `the reasons for failed checks are on every page of the full report, after its notes`() {
        val failing = reportWithFailedChecks(mapOf("com.example:a" to notFound("a")), skipped("a")).projects.single()
        val other = failing.copy(path = ":lib", updateCheckFailures = emptyMap())
        val report = GradleDependencyReport(listOf(failing, other), notes = listOf("a note"))
        val expected = block(1, notFound("a"))

        val first = tools.formatDependencyReport(report, PaginationInput(offset = 0, limit = 1), checkUpdatesEnabled = true)
        val second = tools.formatDependencyReport(report, PaginationInput(offset = 1, limit = 1), checkUpdatesEnabled = true)

        assertTrue(first.contains("Note: a note\n$expected\n\nProject: :app"), "Output:\n$first")
        assertTrue(second.contains("Note: a note\n$expected\n\nProject: :lib"), "Output:\n$second")
        assertTrue(first.contains("- com.example:a:1.0 [UPDATE CHECK SKIPPED]\n"), "The mark doesn't change. Output:\n$first")
    }

    @Test
    fun `a failure whose dependency the version filter dropped isn't shown`() {
        val kept = skipped("kept").copy(id = "com.example:kept:2.0", version = "2.0")
        val unfiltered = reportWithFailedChecks(
            mapOf("com.example:kept" to notFound("kept"), "com.example:dropped" to notFound("dropped")),
            kept, skipped("dropped")
        )
        val report = filterDependencyTree(unfiltered, DependencyFilterMatcher(null, Regex("2\\.0")))

        val summary = tools.formatUpdatesSummary(report, PaginationInput.DEFAULT_ITEMS)
        val full = tools.formatDependencyReport(report, PaginationInput.DEFAULT_ITEMS, checkUpdatesEnabled = true)

        assertTrue(summary.contains(block(1, notFound("kept")) + "\n- com.example:kept"), "Output:\n$summary")
        assertTrue(full.contains(block(1, notFound("kept"))), "Output:\n$full")
        assertFalse(summary.contains("com.example:dropped"), "Output:\n$summary")
        assertFalse(full.contains("com.example:dropped"), "Output:\n$full")
    }

    @Test
    fun `a disabled repository's real error is shown though the version filter dropped its dependency, in either Gradle's wording`() {
        listOf<(String) -> String>({ disabled(it) }, { disabledBefore88(it) }).forEach { disabledOf ->
            val kept = skipped("kept").copy(id = "com.example:kept:2.0", version = "2.0")
            val unfiltered = reportWithFailedChecks(
                mapOf("com.example:dropped" to unauthorized("dropped"), "com.example:kept" to disabledOf("kept"), "com.example:other" to notFound("other")),
                skipped("dropped"), kept, skipped("other")
            )
            val report = filterDependencyTree(unfiltered, DependencyFilterMatcher(null, Regex("2\\.0")))

            val summary = tools.formatUpdatesSummary(report, PaginationInput.DEFAULT_ITEMS)
            val full = tools.formatDependencyReport(report, PaginationInput.DEFAULT_ITEMS, checkUpdatesEnabled = true)

            val expected = block(1, disabledOf("kept"), unauthorized("dropped"), notFound("other"))
            assertTrue(summary.contains(expected + "\n- com.example:kept"), "Output:\n$summary")
            assertTrue(full.contains(expected), "Output:\n$full")
        }
    }

    @Test
    fun `no block when no check failed`() {
        val report = updatesReport(GradleDependency(id = "com.example:a:1.0", group = "com.example", name = "a", version = "1.0", latestVersion = "2.0", updatesChecked = true))

        assertFalse(tools.formatUpdatesSummary(report, PaginationInput.DEFAULT_ITEMS).contains("Update checks failed"))
        assertFalse(tools.formatDependencyReport(report, PaginationInput.DEFAULT_ITEMS, checkUpdatesEnabled = true).contains("Update checks failed"))
    }

    @Test
    fun `a skipped dependency with no reported failure keeps its bare mark and isn't counted`() {
        val report = reportWithFailedChecks(mapOf("com.example:a" to notFound("a")), skipped("a"), skipped("bare"))

        val result = tools.formatUpdatesSummary(report, PaginationInput.DEFAULT_ITEMS)

        assertTrue(result.contains(block(1, notFound("a")) + "\n- com.example:a"), "Output:\n$result")
        assertTrue(result.contains("- com.example:bare: 1.0 [UPDATE CHECK SKIPPED]\n  Found in:"), "Output:\n$result")
    }

    /** A project whose one configuration lists [count] dependencies. */
    private fun projectWithDependencies(path: String, count: Int) = GradleProjectDependencies(
        path = path,
        sourceSets = emptyList(),
        repositories = emptyList(),
        configurations = listOf(
            GradleConfigurationDependencies(
                name = "compileClasspath",
                description = null,
                isResolvable = true,
                dependencies = List(count) { GradleDependency(id = "com.example:library-number-$it:1.0", group = "com.example", name = "library-number-$it", version = "1.0") }
            )
        )
    )

    @Test
    fun `a page of large projects stops under 10 KB and the next page carries on`() {
        // About 3,600 bytes each, so three would pass the limit.
        val report = GradleDependencyReport(List(5) { projectWithDependencies(":p$it", 90) })

        val first = tools.formatDependencyReport(report, PaginationInput.DEFAULT_ITEMS)
        val second = tools.formatDependencyReport(report, PaginationInput(offset = 2))

        assertTrue(first.utf8Size() <= MAX_TEXT_PAGE_BYTES, "First page was ${first.utf8Size()} bytes")
        assertTrue(first.contains("Project: :p1\n") && !first.contains("Project: :p2\n"), "Output:\n$first")
        assertTrue(first.contains("Showing projects 1 to 2 of 5.\n$PAGE_SIZE_NOTE\nTo see more results, use: `offset=2`, `limit=20`."), "Output:\n$first")
        assertTrue(second.contains("Project: :p2\n"), "Output:\n$second")
    }

    @Test
    fun `a project too large for a page is cut with how to narrow the report`() {
        val report = GradleDependencyReport(listOf(projectWithDependencies(":big", 2000), projectWithDependencies(":small", 1)))

        val result = tools.formatDependencyReport(report, PaginationInput.DEFAULT_ITEMS)

        assertTrue(result.utf8Size() <= MAX_TEXT_PAGE_BYTES, "Page was ${result.utf8Size()} bytes")
        assertTrue(result.contains("Project: :big\n"), "Output:\n$result")
        assertFalse(result.contains("library-number-1999"), "Output:\n$result")
        assertTrue(
            result.contains("\n[Cut here: this one is longer than a page on its own, and the rest of it can't be paged to. Narrow the report with `configuration`, `sourceSet` or `dependency`.]"),
            "Output:\n${result.takeLast(1000)}"
        )
        assertTrue(result.contains("`offset=1`"), "Output:\n${result.takeLast(1000)}")
    }

    @Test
    fun `a page of the updates-only list stops under 10 KB`() {
        val report = updatesReport(*Array(1000) { GradleDependency(id = "com.example:library-number-$it:1.0", group = "com.example", name = "library-number-$it", version = "1.0", latestVersion = "2.0", updatesChecked = true) })

        val result = tools.formatUpdatesSummary(report, PaginationInput(limit = 1000))

        assertTrue(result.utf8Size() <= MAX_TEXT_PAGE_BYTES, "Page was ${result.utf8Size()} bytes")
        assertTrue(result.contains("To see more results"), "Output:\n${result.takeLast(1000)}")
    }
}
