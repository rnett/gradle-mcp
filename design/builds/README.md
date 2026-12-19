# Builds

Running Gradle commands for an agent and letting it read what happened, without parsing console output. This is what agents use most: run the tests, see what failed and why, run them again. The tools are `gradle`, `wait_build` and `query_build`.

## Who uses it

**Agents** run the builds and read the results. The **developer** owns the machine the builds and their daemons run on, decides whether a build may be published as a scan and reads it, and often uses what a background build started, such as a dev server. Agents use it in three modes:

- **The fix loop.** A compile or a module's tests in the foreground, the failure read, the code changed, the same build again: many times a sitting, each run seconds to a few minutes, where what matters is a short answer that points at the one thing to fix.
- **Work that runs on.** A dev server, or a full `check` that takes many minutes, started in the background while the agent does other work, waited on for a line, a task or the end, and stopped when the agent is done with it.
- **Diagnosing a build.** A build that fails before any task runs, after a plugin or Gradle bump or an edit to a build file, read through Gradle's problems report before any build file is opened; or an earlier build gone back over to see why tasks were skipped or where one came from.

## Principles

- **Token efficiency through progressive disclosure.** An agent pays for every line it reads, so a build's first answer is the shortest one that says what happened: the outcome and the few failures that matter, with the call that shows more. From there the agent goes one step deeper at a time, to one test, one task or one problem, and reads the console only as a last resort, by its end, a pattern or a range. The price is that seeing everything takes several calls, and the server keeps each build's whole record in memory so any part of it can still be reached.
- **The developer's build, run as they would run it.** A build runs on the project's own Gradle and the JVM the project asks for, with the command line the agent gives. What the server adds only watches the build, apart from turning off prompts nobody could answer, so it adds no flags of its own to get richer results.
- **Gradle's own words.** Outcomes, skip reasons, failures and problems reach the agent as Gradle reported them, never reworded or classified by the server, so nothing is lost in translation even where Gradle's wording is terse. The one grouping the server adds is the one Gradle's own report and Develocity make: a retried test's attempts are shown together, and called flaky when some failed and some passed, with each attempt's outcome kept as Gradle gave it ([research](../research/test-retries.md)).
- **The agent owns what it starts.** A background build runs until it ends or the agent stops it. The server clears away finished builds, never running ones, so a forgotten dev server holds its daemon until the server exits.

## User requirements

- An agent can run any Gradle command line the developer could run in the project, and learn whether it worked and, if not, which tasks and tests failed and why, without reading the console.
- An agent can read one failed test's failure, stack trace and output by its name, however many tests ran, and tell tests that failed from ones a cancel cut off.
- When the build retries failed tests, an agent can tell which tests are flaky, having failed and then passed within the build, from those that failed every time, and read each attempt's failure.
- An agent can learn why a build failed before any task ran from Gradle's problems report, with the file and line it names.
- An agent can tell, for any task, whether its action really ran, why Gradle skipped it if it didn't, and which plugin or build script registered it.
- An agent can read one task's own output, apart from the rest of the console.
- An agent can start a build that keeps running, carry on with other work, wait until the build prints a line, reaches a task or ends, and stop it by its Build ID.
- An agent can go back to any build it ran earlier in the sitting, running or finished, and read all of the above about it.
- An agent can reach any part of the console: its end, the lines matching a pattern, a range of lines, or all of it written to a file.
- An agent can set the build's JVM and environment when the project needs them, and is told before the build starts when a JVM it names doesn't exist.
- An agent can see how far a build has got while it runs.
- The developer gets the link to a build scan they agreed to, and no scan is published unless the agent asks for one.

## Non-functional requirements

These are beyond the product's own.

- **Same result as the command line.** A build passes or fails as the same command line would at the developer's terminal: the same Gradle, on the JVM Gradle's own precedence picks.
- **Readable through the sitting.** A running build stays readable while it runs, and a finished one through the sitting it ran in, for which an hour after it finished or was last read is enough. Nothing about a build survives a restart of the server.
- **Whatever Gradle the project uses.** Builds run on the project's own Gradle version, back to the oldest the Tooling API can drive (4.0). A view that rests on something only newer Gradle reports, such as the problems report or which plugin registered a task, is empty on older versions ([research](../research/gradle-builds.md)).

## Things and words

- **Foreground** and **background build**: one the `gradle` call waits for and summarises, and one it hands back as a Build ID straight away.
- **Views**: the ways `query_build` reads a build: dashboard, tasks, tests, failures, problems and console.
- **Outcome**: what Gradle says happened to a task. `SUCCESS` means its action ran; `UP_TO_DATE`, `FROM_CACHE`, `NO_SOURCE` and `SKIPPED` mean it didn't, each for its own reason.
- **Problems report**: Gradle's own list of the errors, warnings and advice from configuring and running a build, each with where it came from.
- **Task output**: the lines one task printed, apart from the rest of the console.

## What it does

The `gradle` tool runs any Gradle command line in a project. By default it runs in the foreground: the agent sees progress while it runs and gets a summary when it finishes. The summary stays under 10 KB: its failures, problems and failed tests come first, and the end of the console gets the room left, up to its last 50 lines on a failure and 10 on a success, with the count it shows saying how many fitted. Cancelling a foreground call stops its build, which ends as cancelled. In a client that ends long calls on its own, a foreground build still running shortly before that point is handed to the background: the call returns its Build ID and the calls to wait for it and read it, and the build carries on. The server knows the client by the name it gives as it connects: Codex hands over after about four and a half minutes, Antigravity and any client the server doesn't know after about two and a half, the Claude desktop app's own MCP client, and Claude Code on a shared server, after under a minute, and Claude Code otherwise, opencode and pi never. With `background` it returns a Build ID straight away, for dev servers, long builds and parallel work, and a background build can be stopped by its ID. Instead of the summary, an agent can ask for one task's own output, which comes back led by the Build ID and trimmed to its last 100 lines, fewer when those wouldn't fit on a page, with a clear message when that task is still running or doesn't exist.

The agent controls the build's environment: whether it inherits the server's environment, reads a fresh shell's, or starts empty, plus extra environment variables, system properties, JVM arguments and Gradle arguments. The build runs on the JVM the agent names with `javaHome`; otherwise on the JVM the project's own daemon JVM settings ask for; otherwise on `JAVA_HOME`; otherwise on the Tooling API's default. A `javaHome` that doesn't exist is an error, never a silent fallback. Asking for a build scan publishes one with the terms of service accepted and returns its URL.

`wait_build` blocks until a background build finishes, prints a line matching a regex, or reaches a task, up to a timeout, and returns the end of the console. In a client that ends long calls, one call waits no longer than that client's hand-over time, and an agent that wants longer calls it again. It can match only events after the call. While it waits, the client gets progress per build phase that never reaches 100% until the build has really finished.

`query_build` reads any build run through the server, finished or running, by its Build ID:

- **Dashboard**: status, active tasks, up to three recent failures, and per-phase task counts frozen when each phase finished.
- **Tasks**: each task's outcome, the verbatim reason Gradle gave for skipping it, and the plugin or build script that registered it.
- **Tests**: pass, fail and skip counts, failed tests grouped by suite, each test's output and stack trace, filtering by task, and tests still running or interrupted by a cancel shown as such. A test the build retried is counted and listed once, with its attempts in order when it's opened, and marked flaky when some attempts failed and some passed; the summary and dashboard count and name the flaky tests, and the tests view can list just those. A skipped test is any test Gradle reports as skipped, the tests IntelliJ shows as ignored when it runs them through Gradle; opened by name, it says that Gradle doesn't report why and that the test's source shows it.
- **Failures** and **problems**: Gradle's failures and its problems report. For a failed build, the problems report is where an agent looks before reading build files.
- **Console**: the last lines by default, lines matching a regex with their line numbers, or the whole console written to a file. A range of lines is read by an `offset` counted from the first line, `0` included, and the last lines by leaving `offset` out; each page says which lines it shows out of how many, names the offset of the lines before it, and stays under 10 KB.

A name or prefix that matches exactly one item expands it; an exact name wins over longer names it is a prefix of. An expanded item is read like any other text: whole when it fits on a page, otherwise by lines with `offset` and `limit`, such as for a test that printed a lot; `outputFile` writes it whole. A finished build that wrote a configuration-cache report gives the report's path for the agent to open.

A Build ID is short and random, so one held from before the server restarted, or a mistyped one, names no build; `query_build`, `wait_build` and stopping a build then say that no build has that ID and how to carry on.

## Not this

- Not for reading Gradle's source code. That's [dependency sources](../dependency-sources/README.md).
- No parsing of configuration-cache reports. The server points at the file and the agent reads it.
- Not a CI runner or a build history store. It serves the agent working now. So a test that failed in one build and passed in the next isn't marked flaky.
- No reason for a skipped test. Gradle drops the annotation's reason and the assumption's message before they reach the server, and IntelliJ running the tests through Gradle shows none either ([research](../research/skipped-tests.md)).
- No retrying of its own, and no marking of retries a test framework makes inside itself, such as JUnit Pioneer's or TestNG's, whose failed attempts reach Gradle as skipped or under names of their own, or of those Develocity's Test Distribution makes in the same JVM.

## Where it's heading

Beyond reading what a build did, Builds should help an agent work out why a build is slow or does more work than it should:

- Information that helps diagnose build cache and configuration problems, such as why a task wasn't taken from the build cache or why configuration wasn't reused.
- Build performance information, such as where a build's time went: its slowest tasks and how long configuration took.
- Perhaps even profiling a build, beyond those timings.

The changes already decided for Builds are on the [roadmap](../roadmap.md).

## Notes

- Asking for one task's output used to warn when the task ran for more than ten seconds, a hint to use the build's other views. That warning is gone from the code.
- The scans init script always accepts the terms of service on any Develocity or Gradle Enterprise extension it finds, even when the build already configures one.
- On a Gradle version older than a view needs, the view is empty without saying why: there's no problems report before 8.4, and no registering plugin before 5.1 ([research](../research/gradle-builds.md)). Found 2026-12-05.
