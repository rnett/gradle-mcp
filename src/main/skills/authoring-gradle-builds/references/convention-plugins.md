# Convention plugins

Shared build policy lives in precompiled script plugins in a `build-logic` included build (`pluginManagement { includeBuild("build-logic") }` in settings), applied by ID in each project that wants it. Look at how the build already does this before adding a convention, and follow its naming and its way of reaching the version catalog.

## Gotchas

- Prefer `build-logic` to `buildSrc`. A change in `buildSrc` invalidates the configuration of the whole build and puts it on every project's classpath; an included build gives narrower invalidation. `buildSrc` is fine for a small build whose logic rarely changes.
- A precompiled script plugin is a `.gradle.kts` file under `build-logic/src/main/kotlin/`, and its file name (with the package, if it declares one) is its plugin ID. Settings and init plugins use the `.settings.gradle.kts` and `.init.gradle.kts` suffixes.
- In a precompiled plugin's `plugins {}` block, external plugins take no `version(...)` and no `apply false`. Put the plugin's artifact on `build-logic`'s `implementation` dependencies instead, and the block applies it by ID.
- Precompiled plugins don't get the consuming build's type-safe `libs` accessors. Reach the catalog with `extensions.getByType<VersionCatalogsExtension>().named("libs")`, unless the build already uses another established pattern.
- Don't depend on sibling conventions being applied in order. To configure what another plugin creates, react to it: `pluginManager.withPlugin("org.jetbrains.kotlin.jvm") { ... }`, with `configureEach` and providers inside. It runs at once if the plugin is already applied. Avoid `afterEvaluate` for this: it hides the missing relationship and breaks under isolated projects.
- Keep each convention to one coherent policy and configure through typed, lazy APIs. A convention that reaches into other projects (`allprojects`, `subprojects`, `rootProject.tasks`) couples them and breaks project isolation.
- `build-logic` compiles with the `kotlin-dsl` plugin. Since Gradle 9.7 the embedded Kotlin is 2.4, which no longer accepts `-language-version=1.9` (2.0 is the minimum), and the oldest supported `kotlin-dsl` plugin is 6.2.0, needing Kotlin Gradle Plugin 1.9.22 or later.
- Init scripts and init plugins are for machine-wide or invocation-wide policy only, not for what the repository's own build should declare.

## More info

- Convention plugins: `gradle_docs(path="userguide/implementing_gradle_plugins_convention.md")`
- Structuring builds: `gradle_docs(path="userguide/best_practices_structuring_builds.md")`, whose rationale for this page is in Favor `build-logic` composite builds: `gradle_docs(path="userguide/best_practices_structuring_builds.md#favor_composite_builds", version="current")` and Use convention plugins: `gradle_docs(path="userguide/best_practices_structuring_builds.md#use_convention_plugins", version="current")`
- Kotlin DSL and precompiled script plugins: `gradle_docs(path="userguide/kotlin_dsl.md")`
