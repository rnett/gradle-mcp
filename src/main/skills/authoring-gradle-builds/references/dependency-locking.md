# Dependency Locking

A lock records the versions a configuration resolved, so later resolutions get the same graph instead of newly published versions. It doesn't make an artifact trustworthy (that is dependency verification) or replace declared constraints. The full API is in `gradle_docs(path="userguide/dependency_locking.md")`; lock modes and locking beyond this are in `advanced-gradle-dependencies`.

## Enabling it

```kotlin
// one graph
configurations.named("runtimeClasspath") {
    resolutionStrategy.activateDependencyLocking()
}

// every configuration of this project
configurations.configureEach {
    resolutionStrategy.activateDependencyLocking()
}
```

Locking is per project and per configuration, and each of those boundaries leaks in practice:

- Locking `runtimeClasspath` leaves `testRuntimeClasspath`, plugin classpaths and custom resolvable configurations unlocked.
- Locking the root project locks nothing in subprojects; apply the policy in each project, usually from a convention plugin.
- `buildSrc` and included builds, `build-logic` included, keep their own lock state; lock and commit them separately.
- The buildscript classpath has its own lockfile, `buildscript-gradle.lockfile`, beside the project's `gradle.lockfile`.
- Source dependencies can't be locked.

## Writing and updating locks

`--write-locks` writes lock state only for the configurations the invocation resolves. A run of `dependencies` at the root resolves the root project's configurations only, so make the run resolve every graph CI uses, for example `:app:compileJava :app:test --write-locks` through the `gradle` tool (`using-gradle` runs it).

For an intentional upgrade, change the declaration or constraint, write locks with the smallest run that resolves the affected graphs, read the whole lockfile diff, and commit the declaration and the lockfiles together. Lockfiles are regenerated, never edited by hand.

CI resolves with locking active and without `--write-locks`, so a graph that no longer matches the committed lock fails instead of silently updating. Regenerating locks to make a failing build pass hides the change the failure was reporting.

## Dynamic versions and refresh

With a lock, a dynamic declaration such as `1.+` keeps resolving to the locked version. `--refresh-dependencies` refreshes cached metadata but doesn't rewrite the lock; only `--write-locks` accepts a new version. A pipeline that combines dynamic versions, `--refresh-dependencies` and `--write-locks` unattended turns a metadata refresh into an unreviewed dependency update.

## Format

Gradle 7 and later write one `gradle.lockfile` per project. A build still carrying the pre-7 per-configuration lock directory is migrated by letting the current Gradle write the new format; review the resulting deletions before committing.
