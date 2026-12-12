# Test retries and flaky tests

How a retried test reaches a build run through the Tooling API, and what Gradle and Develocity call flaky. Gathered 2026-12-12 from the sources on each line, and from the observed run below.

## Observed through the Tooling API

Run 2026-12-12 in a scratch project: Gradle 9.9.3 driven by Tooling API 9.9.3 with a `ProgressListener` on test events, JUnit Jupiter 6.1.3 on JDK 17, `maxParallelForks = 2`, `maxRetries = 2`, once with Develocity plugin 4.6.2's `develocity.testRetry` and once with `org.gradle.test-retry` 1.6.6. Neither needed a Develocity server; no scan was published. Both gave the same shape:

- Every attempt has the same class and test name as the first (`p.FlakyTest`, `flaky()`; `param(int)[2]`), as a new descriptor.
- Each retry round runs in fresh workers: new "Gradle Test Executor N" descriptors, with new class suites under them, all under the task's one "Gradle Test Run :test" root. A test's attempts never share a worker. Each round starts `maxParallelForks` workers, so one may finish with no tests. Executor numbers count per daemon, not per build.
- Each attempt reports its own plain result; nothing marks a retry. Only failed tests were retried, except that a parameterized method reran every invocation, so `param(int)[1]` passed twice.
- A fail-then-pass build ends `BUILD SUCCESSFUL`, after the console printed the failed attempts, "11 tests completed, 2 failed" and "There were failing tests"; the root suite still finishes as failed. A test failing every attempt fails the task, the console listing each attempt. `failOnPassedAfterRetry` defaults to false in both.

## The test-retry plugin

- `org.gradle.test-retry`, latest 1.6.6 (2026-09-07), supports Gradle 5.0 and later and is tested with JUnit 4, JUnit 5, Spock and TestNG ([README](https://github.com/gradle/test-retry-gradle-plugin)). It doesn't work with Kotest ([issue #93](https://github.com/gradle/test-retry-gradle-plugin/issues/93), open) and turns itself off for custom test frameworks.
- It retries inside the same `Test` task: "After executing all tests, any failed tests are retried" (README). `RetryTestExecuter` runs Gradle's executer again with only the failed tests, until nothing fails, `maxRetries` is reached or a round has `maxFailures` failures (`plugin/src/main/java/org/gradle/testretry/internal/executer/RetryTestExecuter.java`, HEAD 888acaab, 2026-11-25). Round 2 starts only after round 1 ends.
- Nothing marks an attempt as a retry or numbers it: the descriptors carry only display name, suite, class, method, kind and source, and the plugin adds no metadata ([`JvmTestOperationDescriptor`](https://docs.gradle.org/current/javadoc/org/gradle/tooling/events/test/JvmTestOperationDescriptor.html)). The event shape is under "Observed", above.
- With `classRetry`, a whole class reruns, so tests that passed the first time pass again. Parameterized tests rerun every parameter, and Spock `@Stepwise` and TestNG `dependsOn` rerun the tests they depend on (README). A test that passes twice isn't flaky.
- When a retry leaves nothing failing and `failOnPassedAfterRetry` is false, its default, the task and build succeed (`RetryTestExecuter.java:127-131`); the plugin's own test expects the console to show the test `FAILED` once and `PASSED` once. With `failOnPassedAfterRetry = true` the task fails. A test still failing after the last retry fails the task.
- The root suite stays failed even when every failure later passed, and the task's test counts include every attempt (`TestState.failedChild`, Gradle 9.9.3).

## Telling attempts of one test from different tests

Checked 2026-12-12 against Gradle 9.9.4 source (`TestOperationMapper`, `JUnitPlatformTestExecutionListener`, `JUnitXmlResultWriter`) and the plugin at 888acaab; no build was run.

- The plugin knows a test by its class name and Gradle's test name (`RetryTestResultProcessor.addRetry`, `TestNames`). Through the Tooling API those are `JvmTestOperationDescriptor.getClassName()` and `getMethodName()`, which equals the test's name for a single test.
- On JUnit 5 that name carries an index for each invocation: `add(int)[1]`, `add(int)[2]` for a parameterized test, `rep()[1]` for a repetition, `factory()[1]` for a dynamic test (Gradle's `JUnitPlatformParameterizedTestIntegrationTest`). JUnit 4's `Parameterized` gives `add[0]`; TestNG with parameters gives `method[count](params)`. So class plus name keeps invocations apart and matches the same test across retry rounds.
- The test's display name (`getTestDisplayName()`, `[1] 1`, `repetition 1 of 3`) repeats across methods of one class, so it doesn't. Gradle's `mergeReruns` groups on it within a class, so it can merge two methods' invocations.
- The plugin reruns a parameterized method with every parameter, so invocations that passed the first time pass again.
- Kotest doesn't give Gradle a unique name: its test name is the leaf's own name, so two leaves called `works` in sibling contexts of one spec arrive with the same class and name, in the same worker (Gradle `JUnitPlatformTestExecutionListener.java:376,439` at v9.9.4; kotest master `descriptors.kt`, `DisplayNameFormatting.kt`, read 2026-12-12 by the design critic). Kotest 6 puts the full path only in the test's source. A retry round runs in new workers (observed above), while one class's tests run in one worker per round, so a repeat in the same worker is a different test and a repeat in a later worker is an attempt.

## Develocity's retry

- `test { develocity.testRetry { maxRetries; maxFailures; failOnPassedAfterRetry; failOnSkippedAfterRetry; filter; classRetry } }` has the same behaviour and "effectively the same API" as the plugin, which it replaced from Develocity plugin 3.12; the plugin turns itself off when Develocity's retry is on ([Develocity Gradle plugin 4.6, test retry](https://docs.develocity.ai/gradle/4.6/gradle-plugin/#test_retry)). It is closed source, runs its own executer rather than Gradle's (gradle/gradle PR #40056), and needs no server; run locally its events match the plugin's (observed above). Latest is 4.6.2 (2026-12-08), for Gradle 5.0 and later.
- With Test Distribution, which needs a Develocity server, a test is retried "in the same JVM in which they originally failed unless `retryInSameJvm` is set to `false`", and `maxRetries` applies per partition (Develocity Test Distribution Gradle plugin manual, 3.8, read 2026-12-12). How those attempts appear in test events wasn't observed.
- Develocity's API addresses one execution by work unit, class name, test name and a one-based execution ordinal "in the order the executions ran", and calls a test that passed only after a retry `FLAKY` (Develocity API 2026.4.0, tests endpoints).

## What counts as flaky

- Develocity: a test is flaky when it "fails and succeeds within the execution of a single Gradle task", whichever came first; build scans show attempts as "Execution [N of total]" ([flaky test detection guide](https://docs.develocity.ai/2026.4/guides/flaky-test-detection-guide/)). It also flags tests flaky across builds with the same inputs, which needs a history of builds.
- Gradle's JUnit XML report with `mergeReruns` (since 6.8, off by default) groups a test's executions by name: a failure then a pass becomes one test case with `<flakyFailure>`, a test failing every time one with `<rerunFailure>`s. That is the only place Gradle 9.9.3 itself says flaky; its HTML report lists every attempt with no label.
- IntelliJ IDEA lists each attempt separately, a red row then a green one, with no flaky mark (README screenshot, undated). TeamCity marks a test run several times with different results as flaky.

## Gradle itself

- Gradle 9.9.3 has no retry in the `Test` task and no attempt or flaky field in test events or metadata. Moving the plugin into Gradle is proposed ([gradle/gradle#15174](https://github.com/gradle/gradle/issues/15174), open since 2020; spike PR #40056, a draft "not for merge" last updated 2026-12-03, which adds `Test.getRetry()` running Gradle's own executer again and deprecates the plugin for removal in Gradle 11), not decided.

## Retries inside a test framework

These rerun a test without the plugin, and arrive differently:

| Mechanism | How the repeats arrive |
|---|---|
| JUnit 5 `@RepeatedTest` | A child test per repetition, each with its own name. Repetitions, not retries. |
| JUnit Pioneer `@RetryingTest` | A child per invocation, named `[1]`, `[2]`; failed attempts arrive as skipped with the exception, the last passes or fails ([Pioneer docs](https://junit-pioneer.org/docs/retrying-test/)). |
| TestNG `IRetryAnalyzer` | Same name each time; retried attempts arrive as skipped, the last passes or fails. |
| Spock `@Retry`, Kotest `retries` | Retried inside the framework; Gradle sees one test. |
