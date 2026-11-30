# Plugin development

For binary plugins packaged and applied across builds or repositories. Logic shared inside one repository belongs in precompiled script plugins in `build-logic` ([Convention plugins](convention-plugins.md)).

## Gotchas

- `java-gradle-plugin` generates the plugin descriptors and marker artifacts from `gradlePlugin { plugins { create("...") { id; implementationClass } } }`. Don't write them by hand.
- Since Gradle 9.4, `java-gradle-plugin` puts `gradleApi()` on `compileOnlyApi` instead of `api`, so it no longer leaks onto the runtime classpath of the plugin project's dependents. Code that relied on it being there (a library or test project depending on the plugin project) must declare `gradleApi()` in the scope it needs.
- Expose configuration as an extension of managed properties (`Property<T>`, `DirectoryProperty`, nested managed types), set defaults with `convention(...)` in `apply` so users can override them with `set(...)`, and wire extension properties into task properties with `set(extension.x)`. Calling `.get()` in `apply` reads the value before the user's build script has configured it. Hold no `Project` reference in an extension or task.
- When the plugin configures another plugin's extension or tasks, react with `pluginManager.withPlugin("id") { ... }`; plugin application order isn't a contract.
- Report actionable failures through the Problems API (a stable problem ID, details, severity, solution and a documentation link) and throw only when continuing is unsafe.
- TestKit functional tests need `GradleRunner.withPluginClasspath()`, or the build under test can't find the plugin. Assert on `result.task(":name")?.outcome`, and run the tests against the oldest Gradle version consumers use as well as the current one (`withGradleVersion`). Unit tests that mock `Project` pass where real builds fail.
- Publish with `id("com.gradle.plugin-publish")`, which applies `java-gradle-plugin` and `maven-publish` itself; set `website` and `vcsUrl` in `gradlePlugin {}`. Run `publishPlugins --validate-only` before a real release, and keep portal keys and signing keys in environment variables or the user's `~/.gradle/gradle.properties`, never in the repository.
- Use reverse-DNS plugin IDs (`com.example.my-plugin`) so they can't collide with community plugins.
- Build scripts compile against the public Gradle API JAR, so `org.gradle.internal.impldep.*` isn't reachable from `.gradle.kts` files, and internal packages break across minor releases.

## Researching plugin code

To read the Gradle API a plugin builds on, search Gradle's own source: `search_dependency_sources` with `gradleOwnSource=true` and `searchType="DECLARATION"` (for `Plugin`, an extension base class or a task type), then `read_dependency_sources` with `gradleOwnSource=true`. Check the docs first for public API; source is for exact signatures and behaviour the docs don't pin down.

To find what an applied third-party plugin contributes, read its declaration in `plugins {}` and `pluginManagement {}` first, run the `tasks` and `properties` tasks on the consuming project, then search the plugin's own source on the buildscript classpath with `sourceSetPath=":buildscript"` (or `":app:buildscript"` for a subproject's plugins). Don't infer a plugin's extension or tasks from its ID.

## More info

- Implementing plugins and extensions: `gradle_docs(path="userguide/implementing_gradle_plugins.md")`
- `java-gradle-plugin`: `gradle_docs(path="userguide/java_gradle_plugin.md")`
- Testing plugins with TestKit: `gradle_docs(path="userguide/testing_gradle_plugins.md")`
- Publishing to the Plugin Portal: `gradle_docs(path="userguide/publishing_gradle_plugins.md")`
- Plugin application and resolution: `gradle_docs(path="userguide/plugins.md")`
