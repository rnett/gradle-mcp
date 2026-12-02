# Modules and Settings

Adding projects to a build, what belongs in `settings.gradle.kts`, and keeping projects independent enough for isolated projects. Getting oriented in a build you haven't seen is [using-gradle Build Orientation](../../using-gradle/references/build-orientation.md); included builds are [Composite Builds](composite-builds.md). Background: `gradle_docs(path="userguide/multi_project_builds.md")`.

## Settings and projects

`settings.gradle.kts` owns the build's identity and shape: `rootProject.name`, `include(...)`, `pluginManagement` (plugin repositories and `includeBuild("build-logic")`) and `dependencyResolutionManagement` (repositories, catalogs; see [Dependencies and Catalogs](dependencies-and-catalogs.md)). Project configuration stays in project build scripts and convention plugins.

- Set `rootProject.name`. Without it the name comes from the checkout directory and changes between clones, and with it the project identity in metadata and diagnostics (rationale: `gradle_docs(path="userguide/best_practices_general.md#name_your_root_project", version="current")`).
- Include only real projects, ones with their own sources, dependencies or publication. `include(":a:b")` also creates `:a` as a project, so a nested path can add an empty one (rationale: `gradle_docs(path="userguide/best_practices_structuring_builds.md#avoid_empty_projects", version="current")`).
- Keep sources out of the root project; it coordinates the build (rationale: `gradle_docs(path="userguide/best_practices_structuring_builds.md#no_source_in_root", version="current")`).
- Apply plugins through `plugins {}`, not `buildscript {}` with `apply(plugin = ...)`, whenever the plugin is published with a marker.
- Gradle 9.0 and later fail when an included project or build directory is missing or read-only.

A new module gets its behaviour by applying the project's convention plugins ([Convention Plugins](convention-plugins.md)), never from the root.

## Projects don't configure each other

`allprojects {}`, `subprojects {}`, `project(":other").tasks`, `project(":other").extensions`, `evaluationDependsOn(...)` and reading another project's properties make one project's configuration depend on another's evaluation order. They hide where a setting comes from and are exactly what isolated projects forbids. Instead:

- Shared configuration is a convention plugin each project applies.
- Shared outputs and aggregation go through dependency resolution: the aggregating project declares one `project(":x")` dependency per contributor on a resolvable configuration and feeds the result to a task input. The recipe is in [Configurations and Variants](configurations-and-variants.md#sharing-an-output-with-another-project). Enumerating `subprojects` to build the dependency list reintroduces the coupling.
- A task action never calls `project(...)`.

Implicit lookup of a property or method from a parent project (a child reading a root `extra` property by its bare name) is deprecated since Gradle 9.6 and doesn't happen at all under isolated projects. `findProperty(...)` doesn't fail there, it returns a different value, so look for such reads before enabling isolation. `enableFeaturePreview("NO_IMPLICIT_LOOKUP_IN_PARENT_PROJECTS")` in settings makes every mode behave the isolated way.

## Isolated projects

Isolated projects is incubating (promoted from experimental in Gradle 9.7 and still incubating in 9.9). Enabling it for a build is a setting this skill writes, `org.gradle.isolated-projects=true` in `gradle.properties`; a single trial run with `--isolated-projects` is `using-gradle`'s. The legacy `org.gradle.unsafe.isolated-projects` names are deprecated but still read, and an explicit `false` under either name turns the feature off.

Since 9.7 the build fails on the first violation. For a migration, `org.gradle.isolated-projects.diagnostics=true` alongside it configures projects sequentially so one run reports as many violations as it can. Isolation doesn't skip configuring projects (configuration on demand is ignored while it is on), and it is separate from the configuration cache: a build can satisfy one and not the other. Before enabling it, read the wrapper version: its behaviour still changes between 9.x minors. Docs: `gradle_docs(path="userguide/isolated_projects.md")`.

On Gradle 8.x and 7.x, don't enable it; keep project logic decoupled so a later migration is possible.

## Project properties

Project properties come from `-Pname=value`, `ORG_GRADLE_PROJECT_name`, and `gradle.properties` in the Gradle user home, the project directory and the build root, with an order of precedence between them; check that order before relying on an override (`gradle_docs(path="userguide/build_environment.md")`).
