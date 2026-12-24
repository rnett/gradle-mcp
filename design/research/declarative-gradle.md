# Declarative Gradle, late 2026

What Declarative Gradle is now, who Gradle says should use it, and how this server behaves on a build that does. Gathered 2026-12-23. The site's pages were then written for Gradle 9.10.0-milestone-2.

## Where it stands

- **XDL replaced DCL.** Gradle announced XDL, a new language in `settings.gradle.xdl` and `build.gradle.xdl`, on 2026-12-17 ([announcement](https://blog.gradle.org/declarative-gradle-xdl)). DCL, the prototype's language in `.gradle.dcl` files, still runs in Gradle 9 with no deprecation warning, and Gradle 10.0 removes it. No converter exists ([DCL prototype](https://declarative.gradle.org/resources/dcl-prototype/)). Most articles, and so most of what models remember, describe DCL.
- **Only in 9.10 milestones.** The latest stable release is 9.9.4, which has no XDL; the newest milestone is 9.10.0-milestone-3, of 2026-12-23 (`services.gradle.org/versions`). XDL comes only with the distribution, so no plugin adds it to an older Gradle ([integration](https://declarative.gradle.org/gradle/integration/)).
- **Experimental.** It "can change in any release, without a deprecation period", and its `@Incubating` annotations don't make it an incubating feature ([status](https://declarative.gradle.org/resources/status/)).
- **No published plugins for Java, Kotlin or Android.** Such a build writes its own declarative plugin wrapping the existing ones: a schema, a descriptor and a reaction in Java or Kotlin ([status](https://declarative.gradle.org/resources/status/)).
- **Plans, not promises.** Foundations incubating in Gradle 10.0, early 2027, with dependency schemas and version catalogs; Java plugins from Gradle, Kotlin from JetBrains and Android from Google in 2027; stable foundations in 2027. "XDL does not replace the Groovy DSL and the Kotlin DSL. XDL is an additional option" ([roadmap](https://declarative.gradle.org/resources/roadmap/)).

## Who Gradle says should use it

From the [status page](https://declarative.gradle.org/resources/status/):

| Situation | Gradle's advice |
|---|---|
| A new build or side project | Use XDL now |
| An existing build | Try it on a branch |
| Can't update at each release | Wait for the stable foundations, 2027 |
| Needs published plugins for Java, Kotlin or Android | Wait for them, 2027 |
| Uses DCL | Migrate now |

The best-practices pages, in the 9.10.0-milestone-3 docs too, still prefer the Kotlin DSL for new builds and don't mention XDL ([general practices](https://docs.gradle.org/9.10.0-milestone-3/userguide/best_practices_general.html)).

## What a declarative build can and can't hold

- Files hold data only. Conditions, environment values and one-off tasks go in a plugin's reaction, settings code in a settings plugin, and shared values in the settings file's defaults and presets, which replace convention plugins ([existing builds](https://declarative.gradle.org/get-started/existing-build/)).
- A `build.gradle.xdl` needs a `settings.gradle.xdl`. Projects can then move one at a time, and the rest keep their Kotlin or Groovy scripts. Declarative plugins can't be configured from those scripts ([existing builds](https://declarative.gradle.org/get-started/existing-build/)).
- Plugins are declared only in settings; a project file has no `plugins` block ([builds](https://declarative.gradle.org/gradle/builds/)).
- A plugin's tests and publishing still need a Kotlin or Groovy script, and Gradle asks authors to wait for 10.0 before publishing one ([announcement](https://blog.gradle.org/declarative-gradle-xdl)).
- `gradle init --type basic --dsl xdl` writes a starter build; `init` refuses `--dsl xdl` for application types ([new builds](https://declarative.gradle.org/get-started/new-builds/)).

## What Gradle ships for agents

A distribution with XDL carries a formatter, a validator and three Agent Skills matched to its version: `xdl-authoring`, `xdl-gradle-authoring` and `xdl-gradle-plugin-authoring`. `gradlew --quiet --print-tools-path` prints their folder, and `xdl-gradle-sync skills <build>` copies the skills into the build's `.agents/skills` and links them from `.claude/skills`. They're to be installed again after each wrapper change ([agent skills](https://declarative.gradle.org/tools/agents/skills/)). The full guides are only on declarative.gradle.org, not in the docs archive on docs.gradle.org.

## This server on an XDL build

Measured 2026-12-23 on Windows with Gradle's [existing-build samples](https://declarative.gradle.org/get-started/existing-build/), on 9.10.0-milestone-2:

- Builds, `query_build`, `inspect_dependencies` and REPL sessions work. Searching and reading dependency sources wasn't tried.
- After an edit to `app/build.gradle.xdl` alone, `inspect_dependencies` answered from the report made before it and said no build file had changed; `fresh` gave the right answer. The snapshot of a build's files knows neither `.xdl` nor `.dcl`, nor a nested build whose settings are in either (`src/main/kotlin/dev/rnett/gradle/mcp/dependencies/BuildFilesSnapshot.kt:27,84-86`).
- `--print-tools-path` fails through the `gradle` tool with "Unknown command-line option", since the Tooling API doesn't take it, and works through the wrapper in a shell. The sync and validate tools then work, on Windows too.
- `gradle_docs` picks the milestone's docs, which hold XDL's API reference and nothing on how to use it.
