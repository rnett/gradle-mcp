---
name: authoring-gradle-builds
description: Writes and changes Gradle build logic, covering build scripts, settings, new modules, convention plugins, version catalogs, toolchains, custom tasks, test setup, publishing, CI, enabling build or configuration caches, wrapper upgrades and deprecation fixes, and the doctor, a build health check or best-practices audit. Use using-gradle to run or diagnose a build without changing it and advanced-gradle-dependencies for resolution rules.
license: Apache-2.0
metadata:
  author: https://github.com/rnett/gradle-mcp
  version: "1.6.0"
---

# Gradle build authoring

What you write here runs in every build of the project, for every developer and CI job, so a mistake that a small build tolerates (an eager read, a cross-project reach, an undeclared input) costs time on every run and surfaces only when the build grows or turns on the configuration cache. Write build logic that is lazy, keeps projects decoupled and works under the configuration cache.

Read `gradle/wrapper/gradle-wrapper.properties` before anything version-sensitive, and the settings file, `gradle/libs.versions.toml` and the existing convention plugins before adding anything: follow the conventions the build already has. For Gradle behaviour, use `gradle_docs` (`gradle_docs(query="tag:userguide <term>")`, `tag:dsl` for syntax, `tag:upgrading` for deprecations). It answers for the wrapper's version when you pass `projectRoot` or the server is configured for the project (`GRADLE_MCP_PROJECT_ROOT`); otherwise it answers for the latest stable Gradle, so pass `version`.

## What depends on the Gradle version

| Behaviour | Gradle 9 | Gradle 8 | Gradle 7 |
|---|---|---|---|
| JVM that runs Gradle | 17 or newer; toolchains still target older JVMs | Java 8 minimum, maximum varies by minor | Java 8 minimum; 7.3+ runs on Java 17 |
| Configuration cache | Stable, opt-in, the preferred mode; enabled by default from Gradle 10 | Stable from 8.1 | Experimental |
| Isolated projects | Incubating from 9.7: `org.gradle.isolated-projects=true` or `--isolated-projects` (the `.unsafe` names are deprecated); fails on the first violation | Experimental; don't enable as a baseline | Not available |
| Version catalogs | Stable | Stable | Stable from 7.4 |
| Multi-string dependency notation (`group = ..., name = ...`) | Deprecated since 9.1, an error in Gradle 10; use `"group:name:version"` or catalog accessors | Supported | Supported |
| Kotlin DSL delegates (`by registering`, `by getting`, `by project`, ...) | Deprecated since 9.6, removed in Gradle 10; use `register`, `named` and `providers` | Supported | Supported |
| External processes at configuration time | Deprecated since 9.8 even without the configuration cache; use a task or `providers.exec` | Configuration-cache error only | Configuration-cache error only |
| Toolchain download | Needs a resolver plugin in settings | Needs a resolver plugin in settings | Automatic (built in since 6.7) |

## Gotchas

- Avoid `afterEvaluate` (and `projectsEvaluated`). It appears to fix an ordering problem while hiding the model relationship that should be explicit, and it breaks under isolated projects. React to plugins with `pluginManager.withPlugin`, and connect values with providers. Where an ordering constraint really can't be expressed any other way, keep it and put an `afterEvaluate-justification:` comment beside it saying what ordering it protects, so the next reader doesn't remove it or copy it.
- Plugin application order isn't a contract: a plugin may apply others. Configure what another plugin creates inside `pluginManager.withPlugin("id") { ... }`.
- Register lazily: `tasks.register`, `tasks.named`, `configureEach`. `tasks.create`, `getByName` and iterating a container realize objects during configuration, and every build pays for them even when the task never runs.
- Everything top-level in a build script runs on every build, so file I/O, network calls, processes and heavy computation there slow every invocation. Do the work in a task action and only wire inputs during configuration.
- Don't resolve a configuration, iterate a file collection or file tree, or call `Provider.get()` while configuring. Pass providers along (`set(provider)`, `from(...)`, `map`, `flatMap`) and read them in the task action. An early `.get()` reads a value before the user's build script has set it and severs the link a later `set` would have followed.
- `set(null)` discards the explicit value and lets the convention apply again; `set(provider)` with a provider that has no value leaves the property with no value, convention or not, so add `.orElse(default)` to an optional provider. See [Managed types and providers](references/managed-types-and-providers.md). Use `convention(...)` for defaults a user can override.
- No `Project` and no `Task.project` inside task actions, and no realized `File` or `Project` held in a task or extension field. The configuration cache can't serialize them. Inject `ProjectLayout`, `FileSystemOperations`, `ExecOperations` or `ProviderFactory`, and model what the action needs as task inputs. See [Advanced configuration](references/advanced-configuration.md).
- Declare every value a task reads as an input and every file it writes as an output, with annotations on the Kotlin getter (`@get:InputFiles`, not `@field:` or a bare annotation, which Gradle doesn't see). An undeclared input means a stale up-to-date result or a wrong build-cache hit. There is no `@InputDirectories`: use `@InputFiles` with `@PathSensitive` for several directories, and give every file input a `@PathSensitive` so absolute paths stay out of the cache key. A task in `--continuous` mode rebuilds only when a declared input changes.
- A `Sync` task deletes everything in its destination that isn't in its sources, so give it a directory nothing else writes to.
- No `allprojects {}` or `subprojects {}`, and no reaching into another project's tasks or extensions. Shared configuration goes in a [convention plugin](references/convention-plugins.md) each project applies; cross-project data goes through configurations and variants.
- Use public API only. Internal packages change without notice between minor releases, and build scripts can't see `org.gradle.internal.impldep.*` at all.
- Declare plugins in `plugins {}` with versions in settings `pluginManagement {}` or the catalog; `apply(plugin = ...)` gives no type-safe accessors.

## The doctor

A build health check, best-practices audit or "Gradle doctor" request runs the assessment in [references/build-health-assessment.md](references/build-health-assessment.md). It reads the build against the best-practices corpus, probes only what reading can't settle, and proposes changes without applying any until the developer chooses.

## The best-practices corpus

`references/best-practices/_index.md` is Gradle's best-practices guide for the server's Gradle version, generated into the installed skill. It is the doctor's primary source. For other authoring, open it when a reference points to one of its pages or when you need the rationale for a practice; `gradle_docs(query="tag:best-practices <term>")` has the same guidance for the wrapper's version, under the same `projectRoot` or `version` condition as above.

## References

| When you are | Read |
|---|---|
| Adding a module or changing settings | [Modules and settings](references/modules-and-settings.md) |
| Adding or changing dependencies, catalogs or repositories | [Dependencies and catalogs](references/dependencies-and-catalogs.md) |
| Locking dependency versions | [Dependency locking](references/dependency-locking.md) |
| Writing a convention plugin or `build-logic` | [Convention plugins](references/convention-plugins.md) |
| Including builds (`includeBuild`) | [Composite builds](references/composite-builds.md) |
| Writing a custom task | [Custom tasks](references/custom-tasks.md) |
| Modelling lazy properties, managed types or containers | [Managed types and providers](references/managed-types-and-providers.md) |
| Using build services, value sources or injected services, or making logic configuration-cache safe | [Advanced configuration](references/advanced-configuration.md) |
| Parallelizing task work | [Worker API](references/worker-api.md) |
| Modelling configurations, variants or capabilities | [Configurations and variants](references/configurations-and-variants.md) |
| Setting a JDK toolchain or Java target | [JDK toolchains](references/jdk-toolchains.md) |
| Setting Kotlin compiler options | [Kotlin compiler options](references/kotlin-compiler-options.md) |
| Configuring tests or test suites | [Testing configuration](references/testing-configuration.md) |
| Publishing artifacts | [Artifact publishing](references/artifact-publishing.md) |
| Writing a binary plugin, testing it with TestKit or publishing it | [Plugin development](references/plugin-development.md) |
| Wiring CI or enabling the build or configuration cache | [CI builds](references/ci-cd-builds.md) |
| Configuring build scan publication | [Build scans](references/build-scans.md) |
| Upgrading the wrapper or fixing deprecations | [Upgrading and release notes](references/upgrading-and-release-notes.md) |
| Running a health check | [Build health assessment](references/build-health-assessment.md) |
| Using Kotlin DSL specifics | `gradle_docs(path="userguide/kotlin_dsl.md")` |
| Reasoning about build phases or lifecycle callbacks | `gradle_docs(path="userguide/build_lifecycle.md")`; dataflow actions (`FlowAction`): `gradle_docs(path="userguide/dataflow_actions.md")` |
| Choosing task input and output annotations | `gradle_docs(path="userguide/incremental_build.md")` |
| Copying, syncing, archiving or deleting files | `gradle_docs(path="userguide/working_with_files.md")` |
| Setting up Java source sets or annotation processing | `gradle_docs(path="userguide/java_plugin.md")` |
| Supporting continuous builds | `gradle_docs(path="userguide/continuous_builds.md")` |

## When another skill fits better

- Running tasks or tests, reading a build's result, or diagnosing a failure without changing the build: `using-gradle`. A one-line dependency edit (a catalog entry and its declaration, or a version bump) can be done there too.
- Resolution rules, dependency verification, substitution, capability conflicts, repository content filtering, or dependency cache settings: `advanced-gradle-dependencies`.
- Running project code in a REPL: `interacting-with-project-runtime`.
- Rendering Compose UI: `verifying-compose-ui`.
