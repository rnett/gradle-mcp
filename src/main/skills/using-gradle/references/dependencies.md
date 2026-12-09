# Dependencies

The everyday one-line edit (a catalog entry and its declaration, or a version bump) is described in [SKILL.md](../SKILL.md#everyday-dependency-edits).

## Which configuration to inspect

Declared scopes (`api`, `implementation`, `compileOnly`, `runtimeOnly`, `testImplementation`) say what the build asked for; resolved classpaths (`compileClasspath`, `runtimeClasspath`, `testCompileClasspath`, `testRuntimeClasspath`) say what it got. Inspect a resolved classpath to answer "which version is on it", since a direct declaration isn't necessarily what was selected.

Android variants and Kotlin Multiplatform source sets have plugin-created configuration names (`debugRuntimeClasspath`, `jvmMainCompileClasspath` and the like) that depend on the plugin version, target and variant. Discover them with `resolvableConfigurations` or `dependencies` rather than assuming the Java names.

## Repositories

Read where repositories come from before interpreting a result: `pluginManagement.repositories` in settings for plugins, `dependencyResolutionManagement.repositories` in settings for project dependencies, and any `repositories` block in a project's build file. The two lists are never combined: `dependencyResolutionManagement.repositoriesMode` decides which one a project uses. Under the default, `PREFER_PROJECT`, a project that declares its own repositories uses only those and ignores the settings ones; under `PREFER_SETTINGS` the settings repositories apply and project declarations are ignored with a warning; `FAIL_ON_PROJECT_REPOS` fails the build on a project declaration. Within the list that applies, record order and content filters; order decides which repository supplies a module, and a filter explains why one wasn't asked. Adding or changing ordinary repository declarations is `authoring-gradle-builds`' work; content filtering and repository governance are `advanced-gradle-dependencies`'.

## Reading the graph

`inspect_dependencies` shows each configuration's direct dependencies unless `onlyDirect` is false, which returns the full resolved tree. `dependency` takes a full-string Kotlin regex over `group:name:version[:variant]` to narrow the report to one library; with `onlyDirect` false it finds the library at any depth:

```json
{
  "projectPath": ":app",
  "configuration": "runtimeClasspath",
  "onlyDirect": false,
  "dependency": "^org\\.jetbrains\\.kotlinx:kotlinx-coroutines-core(:.*)?$"
}
```

`dependencyInsight` explains one selection: who requested which version, and why the winner won.

```json
{
  "commandLine": [":app:dependencyInsight", "--dependency", "org.slf4j:slf4j-api", "--configuration", "compileClasspath"],
  "captureTaskOutput": ":app:dependencyInsight"
}
```

## Conflicts

Gradle's default conflict resolution selects the highest requested version unless a platform, a strict constraint, a capability or a resolution rule changes it, so a version higher than the direct declaration is usually expected. Read the resolution path before forcing anything. The fix is a build change, made in the skill that owns it:

| Intent | Change | Owner |
| :--- | :--- | :--- |
| Drop a transitive dependency | `exclude(group = "...", module = "...")` | `authoring-gradle-builds` |
| Align a group of modules | `implementation(platform("group:bom:version"))` | `authoring-gradle-builds` |
| Require a minimum version | a `constraints { }` entry | `authoring-gradle-builds` |
| Force an exact version | `resolutionStrategy.force(...)` or another resolution rule | `advanced-gradle-dependencies` |

When the question is why a version was chosen in a hard case, or which modules depend on a library, `advanced-gradle-dependencies` goes further.

## Freshness and caching

A resolved graph depends on time, repositories and caches. Dynamic versions (`1.+`) and changing modules (snapshots) keep their resolved metadata for 24 hours by default unless the build changes the cache period, so rerunning the same command doesn't recheck the repositories. `--refresh-dependencies` asks the repositories again for this run; it doesn't rerun tasks and doesn't make a changing dependency reproducible.

```json
{"commandLine":[":app:dependencies","--configuration","runtimeClasspath","--refresh-dependencies"]}
```

| Symptom | Likely cause | What to do |
| :--- | :--- | :--- |
| A newer snapshot or dynamic version exists, the graph shows an older one | Cached metadata | Refresh once with `--refresh-dependencies` and record the version selected. |
| Build passes from cache or fails for a module the repository has | `--offline` | Use offline mode only when the absence of network is the point; its graph isn't evidence of what repositories serve. |
| The same coordinates resolve differently after a repository change | Repository order | Keep the order while diagnosing and compare with a refresh; coordinates alone don't say which repository served an artifact. |

A lockfile (`gradle.lockfile`) pins which versions resolve; verification metadata (`gradle/verification-metadata.xml`) checks the artifacts' checksums and signatures. They are separate controls and neither replaces the other. Turning locking on is `authoring-gradle-builds`' work; turning verification on, or changing the cache period, is `advanced-gradle-dependencies`'.

## Updates

`inspect_dependencies` with `updatesOnly: true` lists the dependencies that have newer versions, with the projects using each, across the whole build when `projectPath` is left out; `stableOnly: true` hides pre-releases, and `versionFilter` takes a regex over the whole version to limit candidates (for example `"2\\..*"` to stay on major version 2):

```json
{"projectPath": ":app", "updatesOnly": true, "stableOnly": true}
```

`lookup_maven_versions` with `coordinates: "group:artifact"` lists a library's published versions on Maven Central, Google's Maven repository and the Gradle Plugin Portal; a plugin is looked up by its marker, `"<plugin id>:<plugin id>.gradle.plugin"`.

## Gradle docs

- Dependency management basics: `gradle_docs(path="userguide/dependency_management_basics.md")`
- Viewing and debugging dependencies: `gradle_docs(path="userguide/viewing_debugging_dependencies.md")`
- Conflicts and constraints: `gradle_docs(path="userguide/dependency_constraints_conflicts.md")`
- Caching, refresh and offline mode: `gradle_docs(path="userguide/dependency_caching.md")`
