# Composite Builds

Authoring a build that includes other builds. Running and addressing tasks in a build that already has included builds is [using-gradle Included Builds](../../using-gradle/references/included-builds.md); diagnosing why a substitution did or didn't happen is [Substitution and Composites](../../advanced-gradle-dependencies/references/substitution-and-composites.md). The full model is in `gradle_docs(path="userguide/composite_builds.md")`.

## An included build is a separate build

`includeBuild("../some-library")` in `settings.gradle.kts` adds a complete build with its own settings, `gradle.properties`, plugins and configuration; it is not a subproject. The including build can't reach its projects with `project(":...")` (that throws `UnknownProjectException`), can't configure it, and its root settings and properties don't apply there. Three things couple the builds, and nothing else does:

- dependency substitution: an external coordinate resolves to a project of the included build;
- plugin resolution: `pluginManagement { includeBuild(...) }` supplies plugins;
- task dependencies: `gradle.includedBuild("some-library").task(":assemble")`.

Put a durable composite in settings. `--include-build` on the command line lasts one invocation, which suits an experiment and nothing you'll repeat.

## Substitution matches `group:name`

Gradle substitutes an included build's project for any external dependency matching that project's `${project.group}:${project.name}`; no rule is needed. The requested version is not part of the match, so it doesn't have to equal the included project's version. The main build's own projects are not substitution targets unless it includes itself with `includeBuild(".")`.

```kotlin
// root/build.gradle.kts: resolves to the some-library project when its group:name is com.example:some-library
dependencies {
    implementation("com.example:some-library:1.0")
}
```

When the included project's coordinates don't match what consumers request (an unset `group` makes it `undefined:<name>`, or a publication with custom coordinates), declare the substitution on the include:

```kotlin
includeBuild("anonymous-library") {
    dependencySubstitution {
        substitute(module("org.sample:number-utils")).using(project(":"))
    }
}
```

A substituted dependency always points at the project's own variants, so a build whose published metadata differs from them (a POM edited at publication, a capability or variant declared only in the publication) behaves differently in the composite than from the repository.

## Plugins and build logic

`pluginManagement { includeBuild("build-logic") }` makes that build's plugins, precompiled script plugins included, resolvable by ID. It is the usual home for convention plugins ([Convention Plugins](convention-plugins.md)); include a build there or at the settings root depending on what it supplies, not both without a reason.

Prefer a `build-logic` included build to `buildSrc` for anything beyond a little logic: a `buildSrc` change invalidates the configuration of the whole build, while an included build gives narrower invalidation.

## Nesting

A composite that includes another composite is flattened: every included build, however deeply nested, joins the same build tree. Each included build needs a unique build path, taken from its directory name, that doesn't collide with a project path in the root build; rename one with `includeBuild("dir") { name = "other-name" }`.

## Cross-build task wiring

```kotlin
tasks.register("buildAll") {
    dependsOn(gradle.includedBuild("some-library").task(":assemble"))
}
```

Address the included build by its build name and depend on its task; read the task's real path from the included build (`using-gradle` can list its tasks) rather than guessing it.

## Version notes

- Gradle 9.0 and later fail when an included build directory is missing or read-only, so don't leave an `includeBuild` pointing at an optional placeholder.
- Gradle 7.0 to 7.5 need the full included-build name in task paths; 7.6 and later accept an unambiguous abbreviation.
