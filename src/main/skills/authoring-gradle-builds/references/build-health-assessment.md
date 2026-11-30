# Build health assessment (the doctor)

The developer asks for this before a release, an upgrade or a cleanup, and acts on your report by choosing which proposals to apply. A finding is worth what it lets them decide: the practice the build departs from, the evidence that it does, and the change that would fix it. A report padded with weak findings teaches them to skim, so a healthy build gets a short report.

You are judging the build against Gradle's practices: structure, build logic hygiene, laziness and caching posture, wrapper, toolchain and repository hygiene, and what will break on the next Gradle major. You are not reviewing the build logic as code. A mistake you notice while reading, such as a path that doesn't exist, is worth reporting, but going looking for bugs in the scripts is a different job.

## Where the knowledge comes from

The [best-practices corpus](best-practices/_index.md) is your primary source. Its index carries an area summary and a Browse-by-Tag list; read those, then the area pages that apply to this build, and review the build against each. Its first lines say which Gradle version it was generated from. When the wrapper is newer than that, say so at the top of the report: practices added since may be missing from the assessment.

For the wrapper's own version, `gradle_docs` is current when you pass `projectRoot` or the server is configured for the project (`GRADLE_MCP_PROJECT_ROOT`); otherwise pass `version`: the upgrading guide (`gradle_docs(path="userguide/upgrading_version_<N>.md")`) and the release notes (`gradle_docs(query="tag:release-notes <term>")`) say what is deprecated and when it is removed. [Upgrading and release notes](upgrading-and-release-notes.md) lists the pages. The rest of this skill's references hold the detail for each area when a finding needs it.

## Read first, probe only what reading can't settle

Most findings come from reading. Start with `gradle/wrapper/gradle-wrapper.properties`, then the settings file, `gradle/libs.versions.toml`, `gradle.properties`, the build logic (`build-logic/`, `buildSrc/` or an included plugin build) and the module build files. A missing optional file or a single-module layout is the build's shape, not a finding.

Run a probe through the `gradle` tool only when reading can't answer the question:

- Which deprecated APIs the build actually exercises: `commandLine=["help", "--warning-mode", "all"]`. Each deprecation it prints is a finding.
- Whether the configuration cache stores and is reused: run a representative task, such as `assemble`, with `--configuration-cache` twice and read whether the second run reused the entry. `help` doesn't show it, since its graph holds none of the build's real tasks.
- Whether dependency or plugin versions are stale or pre-release: `inspect_dependencies` with `checkUpdates=true`.
- Problems from a build the developer already ran: `query_build` with `kind="PROBLEMS"`.

Don't run full builds or test suites for the assessment, and don't publish a build scan. When a probe fails or can't run, assess from the files and say in the report which probes ran and which didn't.

## The report

Lead with a summary: the wrapper version, the probes that ran or were skipped, the freshness note when it applies, how many findings there are by severity, and the few changes you would make first.

Then the findings, grouped by area (structure, build logic, dependencies, performance, reproducibility, or whatever fits the build). Each one gives:

- the practice, with a pointer to the corpus page or `gradle_docs` page it comes from;
- the evidence: a file and line, or the probe output;
- the proposed change;
- a severity. A deprecation is high when its removal lands in the next Gradle major according to the upgrading guide, and medium otherwise. A risk is high when it reaches production-facing modules. Everything else is medium, low or informational by impact.

Name the areas that are healthy in a line, so the developer knows they were checked.

A finding reads like this:

```markdown
**Dependencies — pre-release Kotlin in a production module** (high)
Practice: depend on stable releases in production-facing code ([corpus: dependencies](best-practices/_index.md)).
Evidence: `gradle/libs.versions.toml:8` sets `kotlin = "2.2.0-RC"`, used by `:app` through `build.gradle.kts:18`.
Proposed change: move the `kotlin` version to the latest stable release, or confine the pre-release to a non-production module.
```

End by asking which proposals to apply. Change nothing until the developer chooses. Apply the chosen ones with this skill's references (dependency resolution work belongs to `advanced-gradle-dependencies`), then re-check each one the cheapest way, by re-reading the file or re-running the probe, before calling it fixed.

Write the report in the conversation; write it to a file only when the developer asks.
