# Testing

## Choosing what to run

Start with the tests the change touches, a class or a method, and run the whole suite (`test` or `check`) once those pass or when the failure looks systemic. A filtered run gives you a result in seconds and a failure list you can read; a full suite run to check one fix mostly costs time.

`--tests` takes fully qualified test names, not file paths, and multiple `--tests` flags add up:

| Selection | Example |
| :--- | :--- |
| One class | `--tests "com.example.UserTest"` |
| One method | `--tests "com.example.UserTest.testLogin"` |
| Classes by pattern | `--tests "com.example.*Test"` |
| All methods of a class | `--tests "com.example.UserTest.*"` |

Pick the test task before the filter. `test`, `check`, `jvmTest`, `testDebugUnitTest` and Android's connected or device tasks are different tasks, and a valid pattern on the wrong one runs nothing relevant. In a Kotlin Multiplatform build, target the platform's task; on Android, unit tests (`test<Variant>UnitTest`) and instrumented tests (`connectedCheck`) are separate. Discover the real task names with `:<project>:tasks` first.

## Tests that ran nothing

A test task can pass having executed zero tests, so confirm the executed count before reporting a pass. With a `--tests` filter that matches nothing, the result depends on the task's `failOnNoMatchingTests`. On Gradle 9.0 and later, the `test` task with test sources and no filter fails when it discovers no tests, but a custom `Test` task that relied on the removed default classpath convention is skipped and silently runs no tests. `--test-dry-run` (Gradle 8.3 and later) goes through test selection and writes the reports without running the tests, which shows what a filter selects.

Additional JVM test suites from the `jvm-test-suite` plugin, such as an `integrationTest` suite, are their own `Test` tasks and are part of `check` only if the build wires them in. Run the suite's task directly and check its count.

`forkEvery` and `maxParallelForks` trade isolation for throughput; a low `forkEvery` hides a flaky test's shared state rather than curing it. For an intermittently failing test, a published [Build Scan](https://develocity.ai/product/build-scan/) can surface [Flaky Tests Detection](https://develocity.ai/product/flaky-tests-detection/) and per-test timing across runs to separate environmental flakiness from a real regression; when the same failure keeps recurring across builds and blocking CI, [Failure Analytics](https://develocity.ai/product/failure-analytics/) groups those failures by root cause so you can address the underlying issue instead of each occurrence. Develocity publishes an [llms.txt](https://develocity.ai/llms.txt) catalog and serves its product pages as Markdown when fetched with `Accept: text/markdown`. Publishing that scan still needs the developer's explicit agreement; see the scan rule in [SKILL.md](../SKILL.md).

## Reading failures

Read test results through `query_build(kind="TESTS")`, not through `captureTaskOutput` or the console:

1. `query_build(buildId=ID, kind="TESTS", outcome="FAILED")` lists the failed tests by full name. Add `taskPath=":app:test"` to narrow the list to one test task; it matches task paths by prefix, and an exact path wins over longer ones, so `:app:test` doesn't also pick `:app:testDebugUnitTest`.
2. `query_build(buildId=ID, kind="TESTS", query="com.example.UserTest.testLogin")` shows that test's failure, stack trace and console output. A query that matches one test name expands it; an exact name wins over longer names it prefixes. When the same test ran in more than one task, the query lists it once per task; add `taskPath` to open one.
3. When the build retries failed tests (the test-retry plugin or Develocity's `testRetry`), a retried test counts once. It is FLAKY when it both failed and passed, and FAILED only when it never passed, so a build can pass with flaky tests in its summary. `outcome="FLAKY"` lists them, and opening one shows a line per attempt, then each attempt's failure and output in turn.
4. `query_build(buildId=ID, kind="CONSOLE", query="<regex>")` finds the log lines around a failure, for environment problems the test's own output doesn't show.

A flaky test in code your change touched may be a race or ordering bug you introduced, not noise: tell the developer about it rather than reporting a clean pass.

When the test task failed but TESTS shows no failed test, the failure happened outside any one test, for example a test framework that failed to start or a misconfigured task. Read `query_build(kind="FAILURES")` and the console for it.

## Rerunning tests

`--rerun` forces the test task's action to run again even when it is up to date or cached. On Gradle 7.0 to 7.5, use `cleanTest test` if the build has `cleanTest`, otherwise `--rerun-tasks`. Keep `clean` out of test diagnosis: it deletes every output in the project, including the reports you are reading, when only the test task needs to run again.

## Gradle docs

- Testing on the JVM, filtering and reports: `gradle_docs(path="userguide/java_testing.md")`
