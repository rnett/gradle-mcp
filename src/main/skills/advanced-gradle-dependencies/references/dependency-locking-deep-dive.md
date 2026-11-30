# Dependency Locking Deep Dive

Lock modes, what a lockfile covers, and why a locked build behaves as it does. Turning locking on, generating locks and committing them are in `authoring-gradle-builds`' [Dependency Locking](../../authoring-gradle-builds/references/dependency-locking.md).

## Lock Modes

- `DEFAULT`: pins what each dynamic or range declaration (such as `1.+`) resolved to, and fails the build when a locked entry no longer matches, a locked module goes missing, or resolution adds a dependency the lock state doesn't list.
- `STRICT`: in addition, fails when a configuration marked as locked has no lock state, so a new configuration can't resolve unlocked.
- `LENIENT`: still pins dynamic versions, but added or removed dependencies and shifting transitives are no longer errors; meant for exploring nightly or snapshot builds.

Choose by how loudly the build must reject drift. Set it with `dependencyLocking { lockMode = LockMode.STRICT }`; check the API against the wrapper's Gradle version.

## What Is Locked

Locking applies per resolvable configuration and per project:

- Each project has its own `gradle.lockfile`; included builds and `buildSrc` or `build-logic` keep their own lock state.
- Locking `runtimeClasspath` doesn't lock `testRuntimeClasspath`, plugin classpaths or custom resolvable configurations.
- Buildscript dependencies lock into a separate `buildscript-gradle.lockfile`.
- Source dependencies don't take part in locking.

"Unlocked when I expected it locked" usually means the graph resolves through a configuration without locking enabled.

## How Locks Are Enforced

Locked versions are added as `strictly()` constraints:

- A direct declaration lower than the lock resolves to the locked version (declared `1.0.0`, locked `1.2.0`: resolves `1.2.0`).
- A direct declaration higher than the lock fails resolution, because it conflicts with the strict lock.
- A transitive resolving to a different version is pinned to the locked one.

So "my locked build failed when I declared a newer version" is the lock working. Accept the new version with a reviewed `--write-locks` run rather than removing the lock or widening the declaration.

## Locking Behaviour Notes

- `--refresh-dependencies` refreshes metadata but doesn't rewrite lock state; the lock stays authoritative.
- Regenerating locks to make a failing build pass hides a real resolution change. Regenerate through the dependency-update workflow and review the diff.
- Lockfile layout has changed across major Gradle versions; generate with the target wrapper and test a broad rewrite before committing it.
- Dynamic versions, `--refresh-dependencies` and `--write-locks` together in an unattended pipeline means nobody reviews what changed.

## Generating and Updating Locks

`dependencyLocking { lockAllConfigurations() }` locks a project's configurations (the buildscript classpath is locked separately); `resolutionStrategy.deactivateDependencyLocking()` opts one configuration out.

`dependencies --write-locks` writes lock state for every resolvable, locking-enabled configuration it resolves; a custom task that resolves a chosen set works when some configurations can't resolve on a given platform. Lock state is written only if the build succeeds. `--update-locks g:n` updates the entries for specific modules instead of the whole file, and `ignoredDependencies` keeps chosen modules out of lock state.

Each lockfile line is `group:artifact:version=configurations`, sorted, and an `empty=` line lists configurations with no dependencies, which keeps review diffs readable.

## Changing Versions

Locking is for fixed versions, not changing ones (`-SNAPSHOT`): a changing module's content changes under the same coordinates, which a lockfile can't pin. Gradle warns when lock state contains changing dependencies; take them out of the locked graph rather than suppressing the warning.

## Locking versus Verification

A lockfile pins resolved versions; it doesn't prove an artifact is trustworthy. Dependency verification authenticates the bytes and the publisher ([Dependency Verification](dependency-verification.md)). Neither replaces the other.

## More info

- Dependency locking: `gradle_docs(path="userguide/dependency_locking.md")`
- Caching and refresh: `gradle_docs(path="userguide/dependency_caching.md")`
- Preventing accidental upgrades: `gradle_docs(path="userguide/how_to_prevent_accidental_dependency_upgrades.md")`
