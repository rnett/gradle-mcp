# Build Orientation

Use this when you meet a Gradle checkout for the first time. If a build has already failed, start from `query_build(kind="PROBLEMS")` instead and come here only for what the problems report doesn't explain.

## First reads

Read `gradle/wrapper/gradle-wrapper.properties` for the Gradle version, then `settings.gradle(.kts)`, then the root and relevant project build files. Then confirm the evaluated model through the `gradle` tool: `projects` for the hierarchy, `:<project>:tasks` for what can run, `:<project>:properties` for property values. Files say what the build declares; these tasks say what Gradle made of it.

| Marker | What it tells you |
| :--- | :--- |
| `gradle/wrapper/gradle-wrapper.properties` | The Gradle distribution and, if present, its checksum. |
| `settings.gradle(.kts)` | Root name, included projects and builds, plugin and dependency repositories, catalogs. |
| Root `build.gradle(.kts)` | The root project's configuration only; it needn't define every project or task, and it may not exist. |
| A project's `build.gradle(.kts)` | That project's plugins, dependencies, extensions and tasks. |
| `gradle.properties` | Project properties and Gradle settings; the user home has its own, which takes precedence ([Build Environment](build-environment.md)). |
| `gradle/libs.versions.toml` | The conventional version catalog. |

Match the build's existing DSL (`.gradle` or `.gradle.kts`) in anything you write, and don't translate syntax while diagnosing.

## Settings decide the project structure

Read settings before interpreting a `:project:task` path or the directory tree: `include(...)` decides which directories are projects. A single-project build may have no settings file. In a multi-project checkout, a missing or empty settings file is a finding in itself, because the paths you expect then don't exist. A root with settings but no root build script is a normal multi-project layout; derive behaviour from settings and the project scripts rather than inventing a root script.

When a root `pom.xml` sits beside Gradle files, treat Maven and Gradle as two candidate builds and let the README and CI files say which one is used; neither necessarily mirrors the other.

## CI files as evidence

Before guessing a repository's usual task paths, test suites, JDK versions, flags or release entry points, read its checked-in CI workflows (`.github/workflows/*.yml` and the like): they show how the build is meant to be run. Confirm each Gradle-specific claim against the evaluated model (`projects`, `tasks`, `help --task`, the wrapper version), since CI files can be stale or templated.

## Generated state

Project `.gradle/` and `build/` hold Gradle's project-local state and task outputs and reports; `GRADLE_USER_HOME` holds caches, daemons, wrapper distributions, global configuration and downloaded JDKs for every build of that user. None of them is source, and none is committed. Before deleting any of them, decide whether the symptom is project-local or user-home-wide and read the reports they hold: deleting first removes the evidence and changes dependency, wrapper and daemon behaviour at once. [Troubleshooting](troubleshooting.md) covers targeted cache and daemon cleanup.

## Applied plugins

Plugins contribute tasks, configurations, extensions and conventions, so identify what is applied before reasoning about where a task or configuration came from; a task's name doesn't say which plugin owns it.

1. Run `buildEnvironment` for the project or build logic in question, and read its `plugins { }` block, to record plugin IDs, versions and classpath dependencies. Run a build and the TASKS view of `query_build` shows each task's registering plugin as its provenance.
2. Run `tasks` and `properties` and map the task groups, configurations, extensions and convention properties to the plugins that added them.
3. Place each plugin as core (shipped with Gradle), community (resolved from the Plugin Portal or another repository) or local (an included build, `buildSrc`, or code in the repository).
4. If origin or behaviour is still unclear, read the plugin's source with `search_dependency_sources` and `read_dependency_sources` scoped to `sourceSetPath: ":buildscript"` (or `":<project>:buildscript"`), and check settings' `pluginManagement` repositories and included builds.

Where a plugin resolves from depends on settings and the wrapper version, so check both before asserting its origin.

Keep build-logic dependencies (the plugin classpath, seen in `buildEnvironment`) apart from project dependencies (configurations such as `implementation` or `runtimeOnly`): a library on one is not on the other.

## Gradle docs

- Core concepts: `gradle_docs(path="userguide/gradle_basics.md")`
- Settings: `gradle_docs(path="userguide/settings_file_basics.md")`
- Build files: `gradle_docs(path="userguide/build_file_basics.md")`
- Plugins: `gradle_docs(path="userguide/plugin_basics.md")`
- Directory layout and Gradle User Home: `gradle_docs(path="userguide/directory_layout.md")`
