# Release Notes Impact Map

Triage aid for step 4 of the ingest-gradle-upgrade workflow. Tag each material ledger item with exactly one domain from Table A, then open the mapped surfaces. Tables B and C are the grep-verified hotspot inventories (seed, not exhaustive — rerun the discovery patterns every ingestion). All paths are relative to the repo root; line numbers were verified at wrapper 9.7.0 and will drift.

## Table A — Release-note domain → surfaces

| Release-note domain | Priority | Project-code surfaces | Shipped-skill surfaces |
|---|---|---|---|
| Configuration Cache improvements | High | `src/main/kotlin/dev/rnett/gradle/mcp/gradle/build/BuildExecutionService.kt`, `RunningBuild.kt` (event/progress capture under config cache); config-cache-sensitive tests | `using-gradle/SKILL.md` Gotchas; `using-gradle/references/troubleshooting.md` "Configuration cache"; `authoring-gradle-builds/references/advanced-configuration.md` |
| Isolated Projects | High | Tooling-layer decoupling: `src/main/kotlin/dev/rnett/gradle/mcp/gradle/GradleProvider.kt`, `gradle/GradleConnectionService.kt` | `authoring-gradle-builds/SKILL.md` "What depends on the Gradle version" table ("Isolated projects" row); `authoring-gradle-builds/references/modules-and-settings.md` "Isolated projects" |
| CLI, logging, and problem reporting | High | Console/problem parsing: `src/main/kotlin/dev/rnett/gradle/mcp/gradle/build/ProblemsAccumulator.kt`, `FailureIndexer.kt`; `--warning-mode` usage in `gradle/GradleArgs.kt` | `using-gradle/references/running-builds.md`, `troubleshooting.md`, `diagnostic-tasks.md` |
| Test reporting and execution | High | `src/main/kotlin/dev/rnett/gradle/mcp/gradle/build/TestCollector.kt`, `BuildExecutionService.kt`; `jvm-test-suite` usage in `build.gradle.kts` | `using-gradle/references/testing.md`; `authoring-gradle-builds/references/testing-configuration.md` |
| Core plugin and plugin authoring enhancements | High | Init scripts `src/main/resources/init-scripts/dependencies-report.init.gradle.kts`, `task-out.init.gradle.kts`, `repl-env.init.gradle.kts`, `scans.init.gradle`; model queries in `gradle/GradleProvider.kt` | `authoring-gradle-builds/references/plugin-development.md`, `custom-tasks.md`, `worker-api.md`, `convention-plugins.md` |
| Tooling and IDE integration | High | `org.gradle.tooling` usage: `src/main/kotlin/dev/rnett/gradle/mcp/gradle/GradleConnectionService.kt`, `GradleProvider.kt`, `GradleArgs.kt` | `using-gradle/SKILL.md` "Working through the tools"; `interacting-with-project-runtime/SKILL.md` |
| Dependency management enhancements | Medium | `src/main/kotlin/dev/rnett/gradle/mcp/dependencies/GradleDependencyService.kt`; `src/main/resources/init-scripts/dependencies-report.init.gradle.kts` | `advanced-gradle-dependencies/references/resolution-mechanics.md`; `using-gradle/references/dependencies.md`; `authoring-gradle-builds/references/dependencies-and-catalogs.md` |
| Build authoring improvements | Medium | `build.gradle.kts`, `settings.gradle.kts`, `gradle/libs.versions.toml` | `authoring-gradle-builds/SKILL.md` version table and Gotchas + `references/modules-and-settings.md`, `convention-plugins.md` |
| Performance improvements | Medium | Invocation defaults (parallelism, cache flags) in `src/main/kotlin/dev/rnett/gradle/mcp/gradle/GradleArgs.kt` | `using-gradle/references/build-environment.md` |
| Security and infrastructure | Medium | Wrapper checksum handling (`validateDistributionUrl` in `gradle/wrapper/gradle-wrapper.properties`); JVM requirements vs `jvmToolchain(21)` | `using-gradle/references/troubleshooting.md` "Wrapper integrity" |
| Promoted features | Always | — | All incubating/stable language across skills — see Table B lifecycle hotspots |
| Fixed issues / Known issues | Always | Repo workarounds — grep issue numbers and `workaround` (Table C) | Troubleshooting references: `using-gradle/references/troubleshooting.md`, `authoring-gradle-builds` and `advanced-gradle-dependencies` references with `workaround` hunks (Table B) |
| Documentation and training | Always | Docs services: `src/main/kotlin/dev/rnett/gradle/mcp/dependencies/gradle/docs/{ContentExtractorService,GradleDocsIndexService,GradleDocsService,HtmlConverter,MarkdownService}.kt` (page-structure changes can break extraction/indexing) | Every `gradle_docs(path=...)` pointer in shipped skills — see Table B pointer hotspots |

Any other subsection present in the notes: map it with the discovery patterns below; if no surface matches, it is non-material and gets covered by the sentinel row of its containing section.

## Table B — Shipped-skill version-sensitive hotspots (re-grepped 2026-11-29, after the skills rewrite)

Lifecycle language (`incubating`):
- `advanced-gradle-dependencies/references/resolution-mechanics.md:48`
- `authoring-gradle-builds/SKILL.md:22`
- `authoring-gradle-builds/references/advanced-configuration.md:122`
- `authoring-gradle-builds/references/managed-types-and-providers.md:68`
- `authoring-gradle-builds/references/modules-and-settings.md:29`
- `using-gradle/references/troubleshooting.md:79`

Lifecycle language (`experimental`, Gradle features only; Kotlin `@OptIn` hits are not lifecycle language):
- `authoring-gradle-builds/SKILL.md:21-22`
- `authoring-gradle-builds/references/dependencies-and-catalogs.md:41`
- `authoring-gradle-builds/references/modules-and-settings.md:29`

Compatibility tables (update rows to NEW):
- `authoring-gradle-builds/SKILL.md:16` (heading `What depends on the Gradle version`)
- `using-gradle/SKILL.md:46` (heading `Compatibility Quick-Reference`)

Upgrade-guide / release-notes pointers (validate page names and links per delta):
- `authoring-gradle-builds/references/upgrading-and-release-notes.md:7-12` — this reference is itself an upgrade artifact: its page pointers and gotchas move with every delta
- `authoring-gradle-builds/references/build-health-assessment.md:11`

`afterEvaluate` hunks (safety rule applies to any edit near them — see the shipped-skills checklist):
- `authoring-gradle-builds/SKILL.md:31`
- `authoring-gradle-builds/references/convention-plugins.md:11`
- `authoring-gradle-builds/references/custom-tasks.md:35`

`workaround` wording (check against `Fixed issues` each delta): none at the last grep; rerun pattern 7.

Per-version notes: the authoring references carry version facts inline ("Gradle 9.0: …", "since 9.1") rather than in `Version notes` blocks; `composite-builds.md` keeps one `## Version notes` section. Pattern 2 finds them all.

Low-churn skills: `interacting-with-project-runtime` and `verifying-compose-ui` are largely version-agnostic — check only JVM/toolchain requirements.

## Table C — Project-code hotspots (confirmed surfaces)

- Tooling API layer: `src/main/kotlin/dev/rnett/gradle/mcp/gradle/{GradleConnectionService,GradleProvider,GradleArgs,InitScriptProvider}.kt`
- Execution/events: `src/main/kotlin/dev/rnett/gradle/mcp/gradle/build/{BuildExecutionService,TestCollector,ProblemsAccumulator,FailureIndexer,RunningBuild}.kt`
- Init scripts: `src/main/resources/init-scripts/{dependencies-report.init.gradle.kts,repl-env.init.gradle.kts,scans.init.gradle,task-out.init.gradle.kts}`
- Dependency reporting: `src/main/kotlin/dev/rnett/gradle/mcp/dependencies/GradleDependencyService.kt`
- Docs ingestion: `src/main/kotlin/dev/rnett/gradle/mcp/dependencies/gradle/docs/{ContentExtractorService,GradleDocsIndexService,GradleDocsService,HtmlConverter,MarkdownService}.kt`
- REPL stack (embedded Kotlin/Groovy version changes): `src/main/kotlin/dev/rnett/gradle/mcp/repl/{ReplManager,ReplEnvironmentService}.kt`; `repl-worker/` (`GlobalResponder`, `KotlinScriptEvaluator`, `Logger`, `ReplOutputStream`, `ReplWorker`, `Responder`, `ResultRenderer` + tests); `repl-shared/` (`ReplProtocol.kt`)
- Build scripts: `build.gradle.kts`, `settings.gradle.kts`, `gradle/libs.versions.toml`
- Best-practices generator: `best-practices-generator/` (`build.gradle.kts`, `src/main/kotlin/dev/rnett/gradle/mcp/bestpractices/GenerateBestPracticesDoc.kt`, test + fixtures)
- Version-pinned tests (review, don't blindly bump — some pin OLD versions deliberately):
  - `src/test/kotlin/dev/rnett/gradle/mcp/GradleVersionServiceTest.kt` (8.7/8.6)
  - `src/test/kotlin/dev/rnett/gradle/mcp/tools/GradleDocsVersionDetectionTest.kt` (8.5/7.6.3)
  - `src/test/kotlin/dev/rnett/gradle/mcp/dependencies/gradle/docs/GradleDocsServiceTest.kt` (9.4.0 fixtures)
  - `src/integrationTest/kotlin/dev/rnett/gradle/mcp/e2e/GradleVersionResolutionIntegrationTest.kt:42` (9.9.9)
- Records: wrapper version line in `.junie/playbook.md`; `Build Verification` record in `AGENTS.md`

## Discovery patterns (rerun every ingestion — inventories drift)

Shipped skills — search `src/main/skills`, `*.md` files:
1. `incubating|experimental` (case-insensitive) — lifecycle language vs `Promoted features`
2. `Gradle \d` — explicit version mentions
3. `Version notes|version-sensitive|Compatibility Quick-Reference|What depends on the Gradle version` — version-scoped blocks and tables
4. `upgrading_version|upgrading_major_version|release-notes` — upgrade-guide/release-notes pointers
5. `gradle_docs\(` — every tool pointer; validate each `path=` against `gradle_docs(path=".", version="NEW")`
6. `afterEvaluate` — safety-rule surface
7. `workaround|Workaround` — fix-obsoolution candidates

Repo code — search `src/main`, `src/test`, `src/integrationTest`, `*.kt`/`*.kts`/init scripts:
8. `<OLD version literal>` — the OLD version escaped as a regex, written `9\.6\.1` when OLD is 9.6.1 — and `<NEW major>\.`: hardcoded versions
9. `workaround|Workaround` — code-level workarounds vs `Fixed issues`
10. `org\.gradle\.tooling` — Tooling API usage vs Tooling/IDE-integration notes
11. `gradleVersion|GradleVersion` in test sources — version-pinned assertions

## Lifecycle-language rules

- **Promoted incubating → stable**: remove "(incubating)"/experimental hedges at every Table B location for that feature; update stable-since versions where the skill tracks them; update the matching Compatibility Quick-Reference row.
- **Removed features**: delete or rewrite guidance immediately; never leave a pointer at a removed API or page.
- **Newly adopted experimental features**: label lifecycle status and version range exactly as the existing compatibility tables do.
- **Deprecations from in-range blocks**: fix the repo usage; in skills, mark the deprecated pattern and name its replacement and removal version when the upgrade guide states one.
