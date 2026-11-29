# Builds

Running Gradle commands for an agent and letting it read what happened, without parsing console output. This is what agents use most: run the tests, see what failed and why, run them again. The tools are `gradle`, `wait_build` and `query_build`.

## What it does

The `gradle` tool runs any Gradle command line in a project. By default it runs in the foreground: the agent sees progress while it runs and gets a summary when it finishes. With `background` it returns a Build ID straight away, for dev servers, long builds and parallel work, and a background build can be stopped by its ID. Instead of the summary, an agent can ask for one task's own output, which comes back led by the Build ID and trimmed to its last 100 lines, with a clear message when that task is still running or doesn't exist.

The agent controls the build's environment: whether it inherits the server's environment, reads a fresh shell's, or starts empty, plus extra environment variables, system properties, JVM arguments and Gradle arguments. The build runs on the JVM the agent names with `javaHome`; otherwise on the JVM the project's own daemon JVM settings ask for; otherwise on `JAVA_HOME`; otherwise on the Tooling API's default. A `javaHome` that doesn't exist is an error, never a silent fallback. Asking for a build scan publishes one with the terms of service accepted and returns its URL.

`wait_build` blocks until a background build finishes, prints a line matching a regex, or reaches a task, up to a timeout, and returns the end of the console. It can match only events after the call. While it waits, the client gets progress per build phase that never reaches 100% until the build has really finished.

`query_build` reads any build run through the server, finished or running, by its Build ID:

- **Dashboard**: status, active tasks, up to three recent failures, and per-phase task counts frozen when each phase finished.
- **Tasks**: each task's outcome, the verbatim reason Gradle gave for skipping it, and the plugin or build script that registered it.
- **Tests**: pass, fail and skip counts, failed tests grouped by suite, each test's output and stack trace, filtering by task, and tests still running or interrupted by a cancel shown as such.
- **Failures** and **problems**: Gradle's failures and its problems report. For a failed build, the problems report is where an agent looks before reading build files.
- **Console**: the last lines by default, lines matching a regex with their line numbers, or the whole console written to a file.

A name or prefix that matches exactly one item expands it; an exact name wins over longer names it is a prefix of. A finished build that wrote a configuration-cache report gives the report's path for the agent to open.

## Not this

- Not for reading Gradle's source code. That's [dependency sources](../dependency-sources/README.md).
- No parsing of configuration-cache reports. The server points at the file and the agent reads it.
- Not a CI runner or a build history store. It serves the agent working now.

## Where it's heading

- Step 8: find out how tests marked `@Ignore` are reported, and whether that matches what the IDE shows.
- Step 9: report test retries, and highlight tests that are flaky.
- Step 11: check that builds behave with Gradle's continuous build mode.

## Notes

- Asking for one task's output used to warn when the task ran for more than ten seconds, a hint to use the build's other views. That warning is gone from the code.
- The scans init script always accepts the terms of service on any Develocity or Gradle Enterprise extension it finds, even when the build already configures one.
- The `gradle` and `query_build` descriptions no longer point at each other the way the 2026-05 tool-selection work intended ("for diagnostics, use `query_build`"; "to run builds, use `gradle`").
