# Troubleshooting

## Contents

- [Triage a failed build](#triage-a-failed-build)
- [Configuration cache](#configuration-cache)
- [Which JVM failed](#which-jvm-failed)
- [Daemons](#daemons)
- [Gradle User Home and cache state](#gradle-user-home-and-cache-state)
- [Wrapper integrity](#wrapper-integrity)
- [Configuration switches](#configuration-switches)
- [Build scans and deprecations](#build-scans-and-deprecations)

## Triage a failed build

The structured records usually hold the answer, and reading them first keeps you from building a theory out of console noise:

1. `query_build(buildId=ID, kind="FAILURES")` gives the failure summary and each failure's ID.
2. `query_build(buildId=ID, kind="PROBLEMS")` gives Gradle's problems report: compilation and configuration problems, their locations, and often a solution.
3. Query the exact failure or problem ID from either list for its full detail and stack trace.
4. `query_build(buildId=ID, kind="CONSOLE")` shows the end of the output, for environment errors that produce no structured record.

| Kind of failure | Signal | Start with |
| :--- | :--- | :--- |
| Configuration | Fails before any task runs; configuration cache errors | `PROBLEMS` |
| Dependency | "Could not resolve all dependencies", "Could not find" | `inspect_dependencies`; [Dependencies](dependencies.md) |
| Compilation | "Compilation failed", unresolved symbols | `PROBLEMS` |
| Test | A test task failed | `TESTS`; [Testing](testing.md) |
| Environment | `JAVA_HOME` not set, "Unsupported class file major version" | [Which JVM failed](#which-jvm-failed) |

If the records aren't enough, rerun with `--stacktrace`, then `--info`. Keep `--debug` for a narrow local diagnosis, and add `--warning-mode=all` when deprecations or an upcoming upgrade are part of the question.

## Configuration cache

Check configuration cache compatibility by running a representative task with `--configuration-cache`, not with `help`, whose work graph holds none of the tasks whose state the cache has to store:

1. Run the task with `--configuration-cache` and note whether the entry was stored or reused.
2. Read `query_build(buildId=ID, kind="PROBLEMS")` for cache problems.
3. Open the HTML report whose path the dashboard prints after `Configuration Cache Report:` (under `build/reports/configuration-cache/`).

`--configuration-cache-problems=warn` turns problems into warnings for a survey. Since Gradle 9.0 a task marked incompatible discards the entry even in warning mode, so a passing warn-mode build doesn't show that anything was stored.

An entry is reused only while its inputs are unchanged: environment variables and system properties read at configuration time, files, the Gradle version and build logic all invalidate it. An input Gradle doesn't track can make a reused entry stale; when configuration logic or plugins changed and a result looks wrong, run once with `--no-configuration-cache` to compare.

## Which JVM failed

The JVM that runs Gradle, the project's compile and test toolchain, forked test workers and the application JVM are separate, each with its own settings. Identify which process failed before changing anything, then change only that process's setting:

- Gradle's supported Java range, with both a minimum and a maximum varying by Gradle minor version, is for the JVM that runs the build, the daemon; the wrapper and the Tooling API client run on older Java. Look the range up in `gradle_docs(path="userguide/compatibility.md")` with `projectRoot` or the wrapper's `version`, so the page matches the wrapper. Through these tools the daemon runs on `JAVA_HOME` unless daemon JVM settings exist (`gradle/gradle-daemon-jvm.properties`, or `org.gradle.java.home` in the project's or user home's `gradle.properties`), which then win, and the `gradle` tool's `invocationArguments.javaHome` overrides both; with none of these, or a `JAVA_HOME` that is unset or not a directory, it runs on the Tooling API's default, the Java the MCP server runs on. Change whichever of those is in force, choosing from that range rather than from `sourceCompatibility`, and don't change the toolchain to fix a daemon JVM error.
- `org.gradle.jvmargs` sizes the daemon, not test workers or applications; an out-of-memory test worker needs the test task's own settings.

[Build Environment](build-environment.md) has the full table of who controls which JVM.

## Daemons

Leave the daemon on for normal local and CI work. A daemon is reused only by builds with a compatible identity: a different Gradle version, Java home or daemon JVM arguments selects a different daemon, or a single-use one, so one run on a disposable daemon doesn't mean daemons are off.

`--status` lists daemons of the Gradle version running the command only, and `--stop` stops only those, so record the wrapper version before reading either as evidence about this build. Use `--stop` to clear stale state or free resources you've shown are held, after recording the failing evidence, then rerun the original invocation. Idle daemons stop on their own after about three hours.

When a daemon disappears mid-build, look for OS memory-pressure events, JVM crash files (`hs_err_pid*.log`) and competing JVMs before raising heap sizes. Leave JVMs you didn't start alone.

## Gradle User Home and cache state

`GRADLE_USER_HOME` holds the dependency caches, local build cache, wrapper distributions, daemon registry and logs, global `gradle.properties`, init scripts and downloaded JDKs. Two runs with different user homes share none of that, so record it before comparing cache or daemon behaviour.

Diagnose the specific cache before deleting anything, and inspect project `.gradle/` and `build/` before removing them; deleting the whole user home to fix one resolution or daemon symptom destroys the evidence and changes dependency, wrapper and daemon behaviour at once. Several Gradle versions can share a user home, but cleanup settings differ: configurable cleanup arrived in 8.0, and a Gradle 7.x wrapper uses its fixed defaults. A writable cache shared across trust boundaries is a supply-chain risk; give each its own user home.

## Wrapper integrity

Before trusting a downloaded distribution, check that `gradle/wrapper/gradle-wrapper.properties` pins a full version and has a `distributionSha256Sum` matching the checksum published for that exact distribution. A version in the URL is not a supply-chain guarantee. When the checksum is missing or doesn't match, stop and report it; fixing the wrapper configuration is a build change for `authoring-gradle-builds`.

```properties
distributionUrl=https\://services.gradle.org/distributions/gradle-<version>-bin.zip
distributionSha256Sum=<checksum for that exact distribution>
```

## Configuration switches

Configuration on demand configures only the projects a build seems to need, which gives wrong results in builds that configure one project from another, so don't treat it as a speed switch. Isolated projects is still incubating; use it only where the wrapper's documentation and the build support it.

## Build scans and deprecations

A [Build Scan](https://develocity.ai/product/build-scan/) (part of [Develocity](https://develocity.ai/)) publishes build metadata: where time went, which inputs changed, which tests flaked. Publish one only with the developer's explicit agreement, given for this build. Runs through these tools accept the Develocity terms of service automatically, through an init script applied whenever `--scan` or `invocationArguments.publishScan` is used, so there is no consent prompt to rely on.

| Situation | Action |
| :--- | :--- |
| The developer agreed to publish | Add `--scan` and take the scan URL from the build output. |
| The developer approved the build's own Develocity server | Publish there as the build is configured; check the plugin's documentation before overriding the server URL. |
| No agreement | Leave `--scan` off and work from `query_build`, `--info` and local reports. |

Deprecations: run with `--warning-mode=all` and decide whether each warning comes from a task, a plugin or the build's own logic. `--warning-mode=fail` turns warnings into a failed build, so use it only as a deliberate migration gate. Gradle 7 builds may use Gradle Enterprise names for the Develocity plugin and its settings.

## Gradle docs

- Command-line flags and `--continue`: `gradle_docs(path="userguide/command_line_interface.md")`
- Configuration cache: `gradle_docs(path="userguide/configuration_cache.md")`, debugging: `gradle_docs(path="userguide/configuration_cache_debugging.md")`
- Daemon: `gradle_docs(path="userguide/gradle_daemon.md")`
- Java compatibility: `gradle_docs(path="userguide/compatibility.md")`
- Gradle User Home and cache cleanup: `gradle_docs(path="userguide/directory_layout.md")`
- Build scans: `gradle_docs(path="userguide/build_scans.md")`
- Wrapper: `gradle_docs(path="userguide/gradle_wrapper.md")`
