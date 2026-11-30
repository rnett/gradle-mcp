# Included Builds

Use this when a build includes other builds, through `includeBuild(...)` in settings or `--include-build` on the command line, and you need to run their tasks or explain what they change. Writing or changing a composite is `authoring-gradle-builds`' work ([Composite Builds](../../authoring-gradle-builds/references/composite-builds.md)).

## Recognizing one

Look for `includeBuild(...)` in `settings.gradle(.kts)`, in the settings body or inside `pluginManagement { }`. An included build is a separate build, not a subproject: its projects don't show in the root's `projects`, `properties` or `dependencyInsight` output, and it is configured on its own. Record each included build's directory and its root project name (`rootProject.name` in its own settings) before addressing its tasks.

## Addressing its tasks

Prefix the task path with the included build's root project name. With `includeBuild("../some-library")`, whose root project is `some-library` and which has a `:core` project:

```json
{"commandLine":[":some-library:core:test"]}
{"commandLine":[":some-library:assemble"]}
```

Discover the paths with `tasks` and confirm with `help --task <path>` rather than guessing; from Gradle 7.6 an unambiguous path may work without the build-name prefix, and on 7.0 to 7.5 it never does.

`--include-build <dir>` includes a build for one invocation only. It suits a one-off experiment; anything you will run again needs `includeBuild(...)` in settings, or the build that worked today fails on the next invocation for no visible reason.

## What changes when builds are included

- A dependency whose `group:name` matches a project of an included build resolves to that project instead of the repository module, and `dependencyInsight` shows the local project as the winner. Check for `includeBuild` before concluding a resolution is wrong.
- Plugins from an included build resolve locally when it is included inside `pluginManagement { }`.
- Each build keeps its own configuration cache, verification metadata and lock state, and root `gradle.properties` values don't reach it the way they reach subprojects. A lockfile or verification change in the root doesn't apply inside it.
- `--rerun-tasks` reruns included builds' tasks too, so it costs even more here.

## Diagnosing a composite

Confirm from settings which builds are included and under which names, discover their task paths, and when a dependency resolves unexpectedly, run `dependencyInsight` to see whether the winner is an included-build project. Fix task addressing here; a wrong `includeBuild` path or name is a settings change for `authoring-gradle-builds`. Rerun the original command to confirm.

## Gradle docs

- Composite builds: `gradle_docs(path="userguide/composite_builds.md")`
- Developing against a local fork of a dependency: `gradle_docs(path="userguide/how_to_use_local_forks.md")`
