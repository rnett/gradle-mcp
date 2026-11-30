# Substitution and Composites

Dependency substitution and composite builds change what a dependency resolves to without editing the consuming declaration. Because either can change the winner, inspect the graph before and after, as for constraints and platforms.

## Dependency Substitution

Substitution replaces one dependency with another during resolution, before variant selection and conflict resolution. It is registered in `resolutionStrategy`:

```kotlin
configurations.all {
    resolutionStrategy.dependencySubstitution {
        substitute(module("com.example:old-artifact"))
            .using(module("com.example:new-artifact"))
    }
}
```

- Module to module: swap an external module for another, such as a renamed artifact.
- Module to project: resolve an external module from a local project during development.
- Scope it to the configurations that need the swap; `configurations.all` changes every graph.

When the intent is really a version bump, an alias or a platform, use that instead.

## Composite Builds

A composite build includes other builds so a module resolves from source instead of a repository. Declaring `includeBuild`, plugin-management inclusion and buildSrc versus composite are authoring questions for `authoring-gradle-builds` ([Composite Builds](../../authoring-gradle-builds/references/composite-builds.md)); this section is about how a composite changes resolution.

Gradle substitutes an included build's projects for external dependencies matching their `group:name`, whatever version was requested or declared; no hand-written `dependencySubstitution` is needed. The main build's projects aren't substitutable this way unless the build includes itself (`includeBuild(".")`). A project with no `group` set offers `undefined:<name>`, which matches nothing useful; the included build then needs an explicit substitution or a group.

Including a build to avoid a version bump is a misuse: the included build replaces the repository version of those coordinates for every consumer in the composite.

### Checking a Local Fork

To check whether a module resolves from a local fork of its sources:

- Confirm `includeBuild("path/to/fork")` is in `settings.gradle.kts` and points at the right directory.
- Confirm the fork's `group` and project name match the external dependency's `group:name`; the version is not part of the match.
- Keep the consumer's declaration as the external coordinate.
- If it still resolves externally, the `group:name` or the path is wrong; fix it in `authoring-gradle-builds`.

## More info

- Dependency substitution: `gradle_docs(path="userguide/resolution_rules.md")`
- Composite builds: `gradle_docs(path="userguide/composite_builds.md")`
- Using a local fork: `gradle_docs(path="userguide/how_to_use_local_forks.md")`
- Gradle API dependencies (`gradleApi()`, `gradleTestKit()`, `localGroovy()`): `gradle_docs(path="userguide/gradle_dependencies.md")`
- Authoring composites: `authoring-gradle-builds`'s [Composite Builds](../../authoring-gradle-builds/references/composite-builds.md) and [Convention Plugins](../../authoring-gradle-builds/references/convention-plugins.md)
