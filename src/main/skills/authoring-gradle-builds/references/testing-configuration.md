# Testing Configuration

The test setup written into the build: framework, extra suites, permanent filters, logging, Multiplatform test runs and test fixtures. Running tests, `--tests` selection, reading results and diagnosing failures are `using-gradle`'s ([testing](../../using-gradle/references/testing.md)). Testing a plugin with TestKit is in [Plugin Development](plugin-development.md). Background: `gradle_docs(path="userguide/java_testing.md")`, `gradle_docs(path="userguide/jvm_test_suite_plugin.md")`.

- [Framework setup](#framework-setup)
- [Additional test suites](#additional-test-suites)
- [Permanent filters](#permanent-filters)
- [Logging](#logging)
- [Kotlin Multiplatform](#kotlin-multiplatform)
- [Test fixtures](#test-fixtures)
- [Aggregation and forking](#aggregation-and-forking)

## Framework setup

Without test suites, JUnit 5 needs three things on the task and classpath, and a missing one fails quietly or late:

```kotlin
dependencies {
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
```

- `useJUnitPlatform()` on every `Test` task that runs JUnit 5 or later. Without it the task uses another framework and finds no tests.
- `junit-platform-launcher` on the test runtime classpath: since Gradle 9.0, Gradle no longer supplies it from its distribution.
- Since Gradle 9.0, a `test` task that has test sources, no filter, and discovers no tests fails, which usually points at the wrong framework. `failOnNoDiscoveredTests = false` turns that off; turn it off only for a task that legitimately has none.
- Since Gradle 9.0, a `Test` task registered by hand no longer borrows the `test` source set's classes and classpath. It runs nothing and passes, so set `testClassesDirs` and `classpath`, or better, make it a test suite.
- `tasks.test` is one task. Custom suites, Multiplatform targets and Android create others; configure by type with `withType<Test>().configureEach`, or by name when one task differs. When the `Test` tasks come from a plugin that may not be applied yet, configure them inside `pluginManager.withPlugin("java") { ... }`.

Versions come from the project's catalog or BOM; look up a current one with `lookup_maven_versions` when adding JUnit.

## Additional test suites

The `jvm-test-suite` plugin (applied by the Java plugins) defines suites, each with its own source set, configurations and `Test` task named after it:

```kotlin
testing {
    suites {
        register<JvmTestSuite>("integrationTest") {
            dependencies {
                implementation(project())
            }
            targets {
                all {
                    testTask.configure { shouldRunAfter(tasks.test) }
                }
            }
        }
    }
}

tasks.named("check") {
    dependsOn(testing.suites.named("integrationTest"))
}
```

- Only the built-in `test` suite sees the production code and its `implementation` dependencies; every other suite declares `implementation(project())` in its own `dependencies {}` block, not the top-level one.
- Suites other than `test` use JUnit Jupiter by default and manage the framework's dependencies themselves; the built-in `test` suite needs its framework chosen explicitly.
- `check` doesn't run additional suites until you wire them in, as above.
- Sources live under `src/<suiteName>/java` or `src/<suiteName>/kotlin`.

## Permanent filters

`filter { includeTestsMatching(...); excludeTestsMatching(...) }` on a `Test` task is a permanent part of the build: the subset of tests that task owns. A one-off selection is `--tests` on a run, which `using-gradle` passes; written into the build script it outlives the debugging session. A filter on `tasks.test` doesn't reach other suites or Multiplatform targets. A filter that matches nothing fails the task unless `filter.isFailOnNoMatchingTests = false`.

## Logging

```kotlin
import org.gradle.api.tasks.testing.logging.TestExceptionFormat

tasks.withType<Test>().configureEach {
    testLogging {
        events("failed", "skipped")
        exceptionFormat = TestExceptionFormat.FULL
    }
}
```

Always include `failed` with `FULL` exceptions so a CI log shows why a test failed. `showStandardStreams = true` floods CI output; keep it for a task or a session that needs it. Console output isn't the result: `using-gradle` reads test results through `query_build`.

## Kotlin Multiplatform

Multiplatform has no single `test` task. Each target has its own test runs and tasks (`jvmTest`, `jsTest`, native ones), so configure the framework on the target and its dependencies in the target's source set:

```kotlin
kotlin {
    jvm {
        testRuns.named("test") {
            executionTask.configure { useJUnitPlatform() }
        }
    }
    sourceSets {
        commonTest.dependencies { implementation(kotlin("test")) }
        jvmTest.dependencies { implementation(libs.junit.jupiter) }
    }
}
```

A JVM-only dependency such as JUnit belongs in `jvmTest`, not `commonTest`. One target's task passing says nothing about the others. The test-run DSL belongs to the Kotlin Gradle Plugin and changes with it, so check the project's Kotlin version before copying it.

## Test fixtures

`java-test-fixtures` gives a module a `testFixtures` source set (`src/testFixtures/kotlin` or `/java`) for helpers, fakes and builders other modules' tests use:

```kotlin
plugins {
    `java-library`
    `java-test-fixtures`
}

// in a consuming module
dependencies {
    testImplementation(testFixtures(project(":core")))
}
```

`testFixturesApi` is for dependencies that appear in the fixtures' public types, `testFixturesImplementation` for the rest. Consume fixtures through `testFixtures(...)`, never by pointing at another module's `src/test` directory, and keep production code out of them.

## Aggregation and forking

An aggregated test or JaCoCo report collects only from suites and projects wired into it, through matching variants. Leave `forkEvery` at `0` unless evidence shows tests leak state into each other: a low value costs a JVM start per batch and hides the leak rather than fixing it.
