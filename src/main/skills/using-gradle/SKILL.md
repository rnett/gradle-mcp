---
name: using-gradle
description: Runs and diagnoses existing Gradle builds through the Gradle MCP tools, covering running tasks and tests, build and test failures, tests that fail only on CI, slow or flaky builds, build scans, configuration cache problems, daemon and JDK issues, dependency trees and updates, one-line version bumps, and Gradle docs and dependency sources. Use authoring-gradle-builds to change build files and advanced-gradle-dependencies for variant or resolution problems.
license: Apache-2.0
metadata:
  author: https://github.com/rnett/gradle-mcp
  version: "1.5.0"
---

# Using Gradle

You are operating someone's existing build: running it, reading what happened and working out why. The developer acts on what you conclude, so the costly mistake here is a confident wrong one: a green build that did no work reported as a pass, a fix tried on the wrong cache, a flag chosen from advice for another Gradle version. Most of what follows is about reading the evidence correctly.

## Working through the tools

Run Gradle through the `gradle` tool rather than `./gradlew` in a shell, and read results with `query_build` rather than parsing console text: the tools keep each build's tasks, tests, failures and problems as structured records you can query by Build ID. Run in the foreground unless the build is a server, a continuous build or parallel work; a background build keeps running until it finishes or you stop it with `gradle(stopBuildId=...)`, so stop it when you're done with it.

For test results use `query_build(kind="TESTS")`; `captureTaskOutput` is for one non-test task's own output, such as a `dependencyInsight` report. [Testing](references/testing.md) has the triage sequence.

Which you read first depends on the situation. For a failed build, call `query_build(kind="PROBLEMS")` before opening build files: Gradle's problems report gives the problem's identity, location and often the fix, and reading scripts first tends to produce a theory the report would have ruled out. For a build you haven't seen before, read `settings.gradle(.kts)` before interpreting any task path or directory, since settings decide which projects exist; [Build Orientation](references/build-orientation.md) covers the rest of first contact.

Gradle behaviour moves between versions, so read `gradle/wrapper/gradle-wrapper.properties` before applying version-sensitive advice, including the advice here. `gradle_docs` answers for the wrapper's version when you pass `projectRoot` or the server is configured for the project (`GRADLE_MCP_PROJECT_ROOT`); otherwise it answers for the latest stable Gradle, so pass `version`. Check the docs before reading source to understand public behaviour; read Gradle's own source (`gradleOwnSource: true`) or a dependency's only when the docs don't pin down what happens at runtime.

## Gotchas

A green build is not evidence that the work ran. Read the task outcomes in `query_build(kind="TASKS")`: `SUCCESS` means the action executed, `UP_TO_DATE` and `FROM_CACHE` mean Gradle reused an earlier result, and `NO_SOURCE` and `SKIPPED` mean nothing ran. The list view shows each task's provenance, the plugin or script that registered it, as a ` (provenance)` suffix after the path, followed, when origins are known, by a `Task Origins:` block counting tasks per plugin. `Provenance:` and `Reason:` lines appear only in the single-task view, which opens when the query is an exact task path or a prefix matching one task; `Reason:` holds Gradle's verbatim skip message and is printed only for `SKIPPED` and `NO_SOURCE` tasks.

The dashboard's `Work:` section counts configuration, dependency-resolution and task-execution items as a snapshot frozen when each phase finished, not live progress, so use it to explain where a finished build spent its work. Its `Configuration Cache Report:` line is a path to an HTML report the server doesn't parse; open it yourself.

A passing test task can run zero tests. On Gradle 9.0 and later, a custom `Test` task that relied on the removed default classpath convention silently stops executing tests, while the plain `test` task with test sources and no filter fails when it discovers none; with `--tests` filters the outcome depends on the task's `failOnNoMatchingTests`. Check the executed-test count before calling a run a pass.

Gradle has three caches that look alike from outside. Task outputs (`UP_TO_DATE`, `FROM_CACHE`) are forced with `--rerun` on one task; dependency metadata for dynamic and changing versions is rechecked with `--refresh-dependencies`, which doesn't rerun tasks; and the configuration cache replays configuration, which a stale entry can make look correct when it isn't. Clearing the wrong one changes nothing, so decide which one the symptom belongs to first. Prefer `--rerun` to `--rerun-tasks`, which reruns every task including those of included builds. After changing how a task's inputs or outputs are tracked, `--rerun` that task rather than trusting a cached outcome; if only `--rerun-tasks` makes a result right, the input tracking is wrong.

`--configuration-cache-problems=warn` lets a build pass while the entry is thrown away: since Gradle 9.0 a task marked incompatible discards the cache entry even in warning mode. A green warn-mode run doesn't show the entry was stored, so treat warning mode as a temporary survey.

`--no-daemon` doesn't mean no daemon JVM. Gradle still starts a single-use daemon when the client's JVM arguments don't match what the build needs, and builds run through these tools use the Tooling API, which always uses a daemon. Confirm the process model before explaining memory use or process counts by it.

`--status` and `--stop` see only daemons of the Gradle version running the command, so record the wrapper version, Java home, JVM arguments and `GRADLE_USER_HOME` before using either to reason about this build's daemons.

`--continue` keeps independent tasks running after a failure, which is useful for listing every failure, but what it lets run is not proof that dependent work succeeds; verify a fix with a fresh targeted run. `--offline` resolves from whatever is cached, so its result says nothing about what the repositories serve now.

When a build has dependency verification on, don't pass `--dependency-verification=off` or `lenient` to get past a failure: the failure is the control working, and the missing or mismatched entry needs review. Whether to turn verification on is a build change for `advanced-gradle-dependencies`.

Publish a build scan only when the developer has explicitly agreed to it. A scan uploads build metadata, and every scan run through these tools, whether `--scan` is in `commandLine` or `invocationArguments.publishScan` is set, applies an init script that accepts the Develocity terms of service on the developer's behalf; no prompt appears, so their agreement is the only consent there is. When a build is slow or a test is intermittently failing, a published [Build Scan](https://develocity.ai/product/build-scan/) (a [Develocity](https://develocity.ai/) capability) can provide task, cache, and resource evidence to compare across runs; if that evidence shows unchanged work recomputed on every run, [Build Cache](https://develocity.ai/product/build-cache/) reuses matching task outputs across local and CI builds. Develocity publishes an [llms.txt](https://develocity.ai/llms.txt) catalog and serves its product pages as Markdown when fetched with `Accept: text/markdown`. Use the scan for that diagnosis, not as a routine habit.

## Compatibility Quick-Reference

Only the differences that change what you run on an older wrapper:

| Feature | Available from | On older wrappers |
| :--- | :--- | :--- |
| `--rerun` | 7.6 | Run `cleanTest test` if `cleanTest` exists, otherwise `--rerun-tasks`. |
| Version catalogs | 7.4 (stable) | Follow the build's existing `buildSrc`, scripts or `ext` properties. |
| Configuration cache | 8.1 (stable) | Use it only to investigate, reading `PROBLEMS` and the HTML report. |
| Gradle 9 daemon JVM | Java 17+ | Look up the exact supported range in `gradle_docs(path="userguide/compatibility.md")`; it applies to the daemon, not the client, and is separate from the project's toolchain. |

## Everyday dependency edits

Adding a library or bumping a version is done here rather than handed off: add or change the entry in `gradle/libs.versions.toml`, declare it in the project's build file (for example `implementation(libs.some.library)`), then run `inspect_dependencies` on the affected configuration to confirm what resolved. Anything beyond that one-line edit is a build change for `authoring-gradle-builds`.

## References

| Read | When |
| :--- | :--- |
| [Build Orientation](references/build-orientation.md) | Meeting a build for the first time: markers, settings, CI files, generated state, applied plugins. |
| [Build Environment](references/build-environment.md) | A value differs between runs or machines: property precedence, environment variables, which JVM a setting controls, proxies, init scripts. |
| [Running Builds](references/running-builds.md) | Choosing task paths and flags, running in the background, slow builds. |
| [Testing](references/testing.md) | Selecting tests, triaging test failures, test tasks that ran nothing. |
| [Troubleshooting](references/troubleshooting.md) | Failure triage, configuration cache, daemon and JVM problems, wrapper integrity, scans and deprecations. |
| [Diagnostic Tasks](references/diagnostic-tasks.md) | Picking a reporting task, finding plugin-provided reports. |
| [Dependencies](references/dependencies.md) | Dependency trees, conflicts, freshness, updates. |
| [Included Builds](references/included-builds.md) | The build uses `includeBuild` or `--include-build`. |

## When another skill fits better

- Changing build files, settings, `gradle.properties`, plugins or CI wiring, or enabling the build or configuration cache: `authoring-gradle-builds`.
- Variant mismatches, why a version was selected, who depends on a library, verification metadata, substitution, locking or dependency cache settings: `advanced-gradle-dependencies`.
- Running code against the project's classes: `interacting-with-project-runtime`.
- Rendering Compose UI: `verifying-compose-ui`.
