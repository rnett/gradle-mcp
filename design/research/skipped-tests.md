# Skipped and ignored tests

How a test that was turned off or aborted reaches a build run through the Tooling API, and how IntelliJ IDEA shows the same tests. Gathered 2026-12-18 from the observed run and the sources on each line.

## Observed through the Tooling API

Run 2026-12-18 in a scratch project: Gradle 9.9.4 driven by Tooling API 9.9.4 with a `ProgressListener` on `TEST`, `TEST_OUTPUT` and `TEST_METADATA`, on JDK 17, with JUnit 4.13.2, JUnit Jupiter 6.1.3, Kotest 6.2.7 and TestNG 7.12.0.

- Every reported skip is an atomic test whose `TestFinishEvent` carries a `TestSkippedResult` with only its start and end time. No output, metadata or other field carries a reason, for any framework or cause.
- These all arrive that way, indistinguishable from each other: JUnit 4 `@Ignore` and `@Ignore("reason")` on a method; JUnit Jupiter `@Disabled`, `@Disabled("reason")`, `@DisabledOnOs` and `@EnabledIf`; failed assumptions in both (`Assume.assumeTrue`, `Assumptions.assumeTrue`, `Assumptions.abort`); Kotest `xtest`, a `!`-prefixed name (the `!` stripped), `enabled = false` and `enabledOrReasonIf`; TestNG `SkipException` and a test skipped because a test it depends on failed.
- A class turned off as a whole (JUnit 4 `@Ignore`, Jupiter `@Disabled` on a class or `@Nested` class) arrives as one skipped atomic test per test method, under a class suite that finishes as successful. A JUnit 4 `@BeforeClass` assumption arrives as one skipped test named `classMethod`; a Jupiter `@BeforeAll` assumption as each test method skipped.
- Kotest's `xcontext` arrives as one skipped test named for the context; the tests inside it never arrive.
- Two cases never arrive as skipped tests: TestNG's `@Test(enabled = false)` produces no event at all, and a Kotest spec marked `@Ignored` arrives only as a class suite that finishes as successful with no tests in it. Gradle's own XML and HTML reports count that spec as one passing test.
- The console prints nothing for a skipped test by default.

## Where Gradle drops the reason

From Gradle's source at tag `v9.9.4` (`https://github.com/gradle/gradle/blob/v9.9.4/`):

- JUnit Platform: `JUnitPlatformTestExecutionListener.executionSkipped(testIdentifier, reason)` discards the reason (`platforms/jvm/testing-jvm-infrastructure/src/main/java/org/gradle/api/internal/tasks/testing/junitplatform/JUnitPlatformTestExecutionListener.java:223-226`). Open as [gradle/gradle#36931](https://github.com/gradle/gradle/issues/36931) (opened 2026-03-03). JUnit 4's `testIgnored` never reads the `@Ignore` value (`JUnitTestEventAdapter.java:451-474`).
- Failed assumptions, aborts and TestNG skips with an exception are kept inside Gradle since 8.14, as the incubating `TestResult.getAssumptionFailure()` ([PR #32883](https://github.com/gradle/gradle/pull/32883), closing [#5511](https://github.com/gradle/gradle/issues/5511)). The JUnit XML report writes them as `<skipped message="..." type="...">` with the stack trace, and the HTML report as "Skip details" (`JUnitXmlResultWriter.java:354-360`, `PerRootTabRenderer.java:229-253`). A Jupiter `@BeforeAll` assumption's message is lost even there. Before 8.14 every skip is a bare `<skipped/>`.
- The Tooling API maps every skipped result to `DefaultTestSkippedResult(startTime, endTime)` and never reads the assumption failure (`platforms/ide/tooling-api-builders/src/main/java/org/gradle/tooling/internal/provider/runner/TestOperationMapper.java:221-233`). `TestSkippedResult` has had no other field since Gradle 2.4, unlike a task's skip, which carries Gradle's skip message.

## IntelliJ IDEA

From intellij-community at commit `72173c92bd52f712cc1107e06ebebfc1df5925f2` and the [test results help page](https://www.jetbrains.com/help/idea/viewing-and-exploring-test-results.html) (dated 2026-12-07):

- Every turned-off, skipped or aborted test, in every framework, is one state, **Ignored** ("The test was skipped or ignored"), counted in the status line as "N ignored" ("1 test failed, 1 passed, 1 ignored"), with a "Show Ignored" filter. A suite with only ignored and passed tests shows "Passed with ignored" (`TestStateInfo.java:61-70`, `TestStatusLine.java:106-150`, `TestsPresentationUtil.java:285-287`).
- Its own JUnit runners pass the annotation's reason and the assumption's message and stack trace, shown in the console pane when the test is selected, or "Test ignored." when there is none (`plugins/junit5_rt/src/com/intellij/junit5/report/TestReporter.java:90-97,135-159`, `plugins/junit_rt/src/com/intellij/junit4/JUnit4TestListener.java:384-386,431-456`, `TestIgnoredState.java:58-69`). Its TestNG runner passes no message.
- Running through Gradle, the default for Gradle projects, it reads the Tooling API's test events from Gradle 7.6 and maps `TestSkippedResult` to Ignored with no message and no "Test ignored." text (`plugins/gradle/src/org/jetbrains/plugins/gradle/service/execution/GradleProgressEventConverter.kt:180-195`, `plugins/gradle/java/execution/events/src/execution/test/runner/events/AfterTestEventProcessor.java:69-71`, `plugins/gradle/java/src/execution/test/runner/GradleConsoleTestListener.java:69-74`). A class turned off as a whole shows as its methods each ignored, as Gradle reports them (`GradleTestEventTest.kt:189-227`).
