# Running Gradle builds for an agent

What the Tooling API, the daemon and build scans do that bears on running builds for an agent and reading them afterwards. Gathered 2026-12-05 against the Gradle 9.9.3 docs, from the sources named on each line.

## What the Tooling API gives, by Gradle version

The Tooling API runs builds on Gradle 4.0 and newer: "the Tooling API 9.0.0 release is compatible with Gradle versions >= 4.0" ([Tooling API](https://docs.gradle.org/current/userguide/tooling_api.html)). The events the build views rest on came later, so a build on an older Gradle gets fewer of them.

| What it feeds | Since Gradle | Source |
|---|---|---|
| Test events | 2.5 | [`OperationType.TEST`](https://docs.gradle.org/current/javadoc/org/gradle/tooling/events/OperationType.html#TEST) |
| A test's own output | 6.0 | [`OperationType.TEST_OUTPUT`](https://docs.gradle.org/current/javadoc/org/gradle/tooling/events/OperationType.html#TEST_OUTPUT) |
| The plugin that registered a task | 5.1; older versions throw `UnsupportedMethodException` | [`TaskOperationDescriptor.getOriginPlugin()`](https://docs.gradle.org/current/javadoc/org/gradle/tooling/events/task/TaskOperationDescriptor.html#getOriginPlugin()) |
| Build phase events | 7.6, incubating | [`OperationType.BUILD_PHASE`](https://docs.gradle.org/current/javadoc/org/gradle/tooling/events/OperationType.html#BUILD_PHASE) |
| Problem events | 8.4; one problem per event from 8.8; problems attached to failures and summaries from 8.12, all incubating. A 9.9.3 Tooling API client decodes them only from 8.6: Gradle 8.4 and 8.5 send details it drops (`BuildProgressListenerAdapter.createProblemEvent` at tag v9.9.3 accepts only `InternalBasicProblemDetails` and `InternalProblemAggregationDetailsV2`; `DefaultProblemDetails` implements the first from v8.6.0, read 2026-12-20) | [`OperationType.PROBLEMS`](https://docs.gradle.org/current/javadoc/org/gradle/tooling/events/OperationType.html#PROBLEMS), [`SingleProblemEvent`](https://docs.gradle.org/current/javadoc/org/gradle/tooling/events/problems/SingleProblemEvent.html), [`Failure.getProblems()`](https://docs.gradle.org/current/javadoc/org/gradle/tooling/Failure.html#getProblems()), [Gradle sources](https://github.com/gradle/gradle) |
| Test metadata | 8.13; key-value metadata 9.4.0, incubating | [`TestMetadataEvent`](https://docs.gradle.org/current/javadoc/org/gradle/tooling/events/test/TestMetadataEvent.html), [`TestKeyValueMetadataEvent`](https://docs.gradle.org/current/javadoc/org/gradle/tooling/events/test/TestKeyValueMetadataEvent.html) |

## The daemon

- The Tooling API always runs builds in a daemon, which stops on its own when system memory is low or after three idle hours, and without a configured maximum heap uses up to 512 MB ([Gradle Daemon](https://docs.gradle.org/current/userguide/gradle_daemon.md)).
- A daemon is reused only on an exact match of Gradle version, Java version and certain JVM arguments and system properties (`-Xmx`, `file.encoding` and others); anything else starts another daemon (same page).
- When the daemon detects heap exhaustion it finishes the running build and restarts before the next one (same page). A daemon can still vanish mid-build, reported as `DaemonDisappearedException`; a Gradle issue tracks it on low-memory machines and with Windows security software injecting DLLs ([gradle/gradle#29958](https://github.com/gradle/gradle/issues/29958), fix noted for 8.14.4 and 9.3 on 2026-09-09).
- Tests that print faster than Gradle drains the console can hang the daemon ([gradle/gradle#15621](https://github.com/gradle/gradle/issues/15621), comment of 2025-01-22).
- A build prompting for input makes an agent wait forever when Gradle thinks the session is interactive, the scans terms-of-service prompt among them ([gradle/gradle#35921](https://github.com/gradle/gradle/issues/35921), 2025-12-03). Gradle 9.6.0 added `--non-interactive` for it; the Tooling API's standard input is empty by default ([`LongRunningOperation`](https://docs.gradle.org/current/javadoc/org/gradle/tooling/LongRunningOperation.html)).

## Build scans on scans.gradle.com

- A scan carries the console output, failure messages and stack traces, test names, outcomes and output, task and dependency details, and the environment: user name, host name and local IP addresses (some can be obfuscated), JVM, OS and hardware. Source code and built artifacts aren't sent, though compiler and test errors may show parts of the code ([Develocity Gradle plugin, captured information](https://docs.develocity.ai/gradle/4.6/gradle-plugin/#captured-information)).
- Anyone with a scan's link can see it; links can't be guessed or found ([access](https://docs.develocity.ai/gradle/4.6/gradle-plugin/#access); [Troubleshooting builds](https://docs.gradle.org/current/userguide/troubleshooting.md)).
- Scans not viewed within three months of being made are removed; a viewed scan stays indefinitely ([Gradle forums, 2020-06-25](https://discuss.gradle.org/t/change-to-scans-gradle-com-data-retention-policy/36657)).
- Publishing accepts the Gradle Technologies Terms of Use (updated 2026-04-02), which give Gradle a perpetual licence to what is submitted ([terms](https://develocity.ai/legal/gradle-technologies-terms-of-use/)). The plugin manual warns against committing agreement to the terms into a project others build ([connecting to scans.gradle.com](https://docs.develocity.ai/gradle/4.6/gradle-plugin/#connecting-to-scans-gradle-com)).

## Sizes of real builds

Published figures are few, and none gives console sizes.

- The Gradle build itself has more than 6,300 tasks ([Gradle blog, 2018-07-09](https://blog.gradle.org/preview-avoiding-task-configuration-time)).
- DuckDuckGo's Android app, 160 modules, runs thousands of tasks and thousands of unit tests; a clean build took about 3 to 7 minutes and its CI 12 to 15 ([Develocity blog, 2026-05-12](https://develocity.ai/blog/duckduckgo-build-cache-optimization/)).
- Spring Boot's mean local build was 2.5 minutes and its CI build about 20 ([Spring blog, 2020-06-08](https://spring.io/blog/2020/06/08/migrating-spring-boot-s-build-to-gradle)); a 300-module Android app's average build went from 68 to 27 minutes ([Develocity blog, 2025-03-26](https://develocity.ai/blog/android-builds-quick-wins-enhance-developer-productivity-develocity/)).
- Large multi-project builds print hundreds of lines of task status alone ([gradle/gradle#35855](https://github.com/gradle/gradle/issues/35855), 2025-11-28).
