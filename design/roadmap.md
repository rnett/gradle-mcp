# Roadmap

Changes the maintainer has decided to build and that aren't built yet, in the order to build them. Ideas not yet decided stay under each feature's "where it's heading". The first four came from the 2026-11-30 revisit of the server and its skills against current models, accepted with "ok this looks good, add roadmap items for each of the things we want to do"; the facts behind them are in [mcp-clients](research/mcp-clients.md), [gradle-agent-tooling](research/gradle-agent-tooling.md) and [sources-mcp](research/sources-mcp.md). The last two were on the repository's earlier `roadmap.md` and stay in that order.

## Fix paging, concurrent docs reads and problem locations

[Gradle docs](gradle-docs/README.md), [dependency sources](dependency-sources/README.md), [builds](builds/README.md). Three defects:

- `read_dependency_sources` returns a whole file and `gradle_docs` a whole page, and both ignore the `offset` and `limit` they take (`DependencySourceTools.kt:154-155`, `GradleDocsTools.kt:54-60`). A large file, such as the JDK's `String.java` in the source tool's own examples, can pass Claude Code's default cap of 25,000 tokens per result. Reads honour paging when given; without it, a file still comes back whole unless it's near that cap, because the 100-line listing default (`Pagination.kt:35`) would split ordinary files.
- Two `gradle_docs` calls at once fail. `ensurePrepared` takes an OS file lock on the version's cache with no in-process lock in front (`GradleDocsService.kt:83-84`), and a second lock from the same JVM throws `OverlappingFileLockException`. The source tools put a striped mutex in front of theirs (`SourcesService.kt:174`, `:395-398`). Parallel agents can hit this today.
- A problem located at a task always shows the literal text `Task: buildTreePath`, missing the `$` (`ProblemsAccumulator.kt:88`), so the task path never appears.

First because the lock bug can bite parallel agents now and the next item makes parallel `gradle_docs` calls routine. The source-tool fix is a bug fix, not new work on tools moving to sources-mcp. No approvals beyond the build. Not checked: whether any docs page passes the 25,000-token cap.

## Bring the tool descriptions up to date

[Server](server/README.md). The tool descriptions follow the decision "Tool descriptions steer, briefly" and the guidance the skills got on 2026-11-29, which they missed:

- Remove the capitalised rules (`DependencySourceTools.kt:89`, `:91`, `:200`, `:203`; `GradleExecutionTools.kt:34`, `:51`), cache internals ("CAS-cached (immutable). Filtered calls use distinct session-view cache entries…", `DependencySourceTools.kt:88`, `:199`), "no longer supported" history, and worked examples except where they teach query syntax such as `fqn:`. Examples in a description narrow how a model uses the tool, and current models over-apply capitalised rules.
- `publishScan` says publishing "requires the MCP client to support elicitation" (`GradleArgs.kt:54`), but the init script accepts the terms itself (`scans.init.gradle:34`). It says instead to publish only with the developer's agreement, since the server accepts the terms of service for them and the build's data leaves the machine.
- `gradle`'s description has an unclosed backtick (`GradleExecutionTools.kt:51`).
- The server instructions (`DI.kt:251-258`) keep sending Gradle work to the tools but give the reason (structured results, background builds to wait on, sources the shell can't reach) instead of "Route all Gradle operations".
- Mark read-only (`readOnlyHint`) the six tools that change nothing: `wait_build`, `gradle_docs`, `lookup_maven_versions`, `inspect_dependencies`, `read_dependency_sources` and `search_dependency_sources`. Claude Code then runs their calls in parallel and Codex stops asking approval for each. Not `query_build`, whose `outputFile` writes wherever the agent says (`GradleBuildLookupTools.kt:596-599`). Two `inspect_dependencies` calls at once share no state or fixed-name files in the server (checked 2026-11-30); whether Gradle itself serialises two builds on one project wasn't checked.
- Leave `kotlin_repl`'s text to the REPL item, which rewrites it. This also works in the builds note that the `gradle` and `query_build` descriptions no longer point at each other. Regenerate `docs/tools/` with `:updateToolsList`.

After the fixes, because the read-only mark on `gradle_docs` needs the lock fix. No story changes, so no approvals beyond the build.

## REPL sessions addressed by ID

[Project runtime](project-runtime/README.md). Parallel agents share one server, and today a second agent's `start` ends the first agent's session, whose next snippet then runs in the other's; agent-config's `ui-verification` and `compose` skills tell agents to avoid the REPL when others may be rendering for this reason. The user agreed to the shape: "you are essentially proposing that the server can have multiple repls, and agents identify which they want by ID? That seems reasonable."

The shape agreed, 2026-11-30:

- `start` without an ID begins a new session and returns its ID; `run` and `stop` require the ID. IDs are only ever minted by the server; a missing or unknown one is an error that says to pass the ID `start` returned.
- `start` with an ID the server knows replaces that session under the same ID, which is how an agent picks up changed sources in one call. Other agents' sessions are left alone.
- A session whose worker exited after 15 idle minutes keeps its ID, so `start` with it restarts in place, and `run` on it says the session ended after 15 idle minutes instead of today's "terminated unexpectedly with exit code 0".
- Rejected: one session per server (the problem); keying sessions by project and source set (two agents on one source set still collide); keying by MCP connection (every agent in a client shares one); `run` without an ID falling back to the only session (it may be another agent's); IDs the agent chooses (two agents can pick alike); restarting only by `stop` then `start` (each forgotten `stop` leaves a JVM holding the project's classpath for 15 minutes); a cap on sessions (restarting by ID and the idle exit bound them); serialising two `run`s on one session (a session belongs to one agent).

What the code already has: `ReplManager` keeps sessions by ID in a `ConcurrentHashMap` and replaces a session started under an existing ID (`ReplManager.kt:59`, `:101-103`); each worker is its own JVM with no shared port or file. The single session is only `ReplTools`' unsynchronised `currentReplSessionId` (`ReplTools.kt:65`, `:121-123`), which goes. An unknown ID today reaches an uncaught `error(...)` (`ReplManager.kt:275`). Exited workers stay in the map (`:139-156`), which is what lets an idled-out ID restart. To update: the tool and parameter descriptions, `docs/tools/REPL_TOOLS.md`, `interacting-with-project-runtime/SKILL.md:16-19` and the `verifying-compose-ui` examples, with each skill's version bumped; and the tests that run without an ID (`ReplToolTest.kt`, `BaseReplIntegrationTest.kt:127-133`, `ReplStabilityIntegrationTest.kt`). Once built, the agent-config warnings (`ui-verification/references/headless_recipes.md:18`, `compose/references/prototyping.md:40`) go stale.

After the description pass, which leaves `kotlin_repl` to this item. Approval 1 writes the agreed shape into the project-runtime pages (what it does, a story with two agents sharing the server, a decision); no approval 2 or 3 expected.

## Retire the best-practices corpus and the doctor

[Skills](skills/README.md), [Gradle docs](gradle-docs/README.md). Decided after the user asked to "check the content we include vs what the tool gives" and "should we package or vendor or suggest installing Gradle's official tools?".

What the check found, 2026-11-30:

- The shipped corpus and `gradle_docs` hold the same 48 best-practice sections from the same seven pages. The corpus adds a one-read index with a summary per practice (`_index.md`, about 16,000 characters); `gradle_docs` has Gradle's own index page (`userguide/best_practices_index.md`, about 11,000, no summaries) and reads each practice by `#fragment`. The corpus copy is damaged: its generator turns some lines of sample output into headings (`GenerateBestPracticesDoc.kt:109`, `:123-126`), deletes every dash-only line (`:116`), and leaves an unclosed `[` in 116 lines of links (`:71`). Gradle has best-practices pages from 8.14; none for 8.10.
- Gradle's `gradle-best-practices` skill audits from a hand-kept catalog of the same practices with detection steps, severities and fixes, and Gradle measures it ([research](research/gradle-agent-tooling.md)). Our doctor is a method over the docs with no catalog or measurement, so audits go to Gradle's skill.
- Suggest Gradle's skills, don't vendor or package them. A vendored copy freezes at our release and misses Gradle's per-release refresh, and a developer who also installs Gradle's gets two copies competing. Fetching them at install adds a third-party download to `install_gradle_skills`, and only Claude Code plugins can declare a dependency on another package. The licence (Apache-2.0, no NOTICE) allows either.
- Wrapper upgrades stay in our authoring skill, which runs the `wrapper` task through the `gradle` tool; Gradle's `gradle-wrapper-upgrade` acts only in a POSIX shell. Ours never pins the distribution checksum (`distributionSha256Sum`), which Gradle's security best practices ask for.

What changes: the `best-practices-generator` module and its build wiring (`build.gradle.kts:62-98`, `:110-118`) and build-time docs download go, about 290 KB per install; so do the doctor (`authoring-gradle-builds/references/build-health-assessment.md` and the `SKILL.md` sections on the doctor and the corpus), `AuthoringDoctorContentTest`, the corpus checks in `SkillToolsTest.kt:87-115`, and the ingest skill's corpus step (`.junie/skills/ingest-gradle-upgrade/SKILL.md:147-149`). The authoring description drops "the doctor, a build health check or best-practices audit", in `SKILL.md` and `UpdateSkills.DESCRIPTIONS`. Its 17 rationale links into the corpus become `gradle_docs` paths of the form `userguide/best_practices_<page>.md#<id>`, all of which resolve (checked 2026-11-30); the 3 that point at `_index.md` go with the doctor. The wrapper upgrade reference gains the checksum step. The README and docs name Gradle's two skills, noting that `gradle-wrapper-upgrade` needs a POSIX shell. Without Gradle's skill installed, "check my build" gets the agent's own review rather than a method.

Approval 1 is given in substance ("ok this looks good", 2026-11-30) and writes the pages when the item starts: "doctor" and "best-practices corpus" leave the product's things and words; the skills README, its build doctor story and its decisions change, with a "not this" line saying audits are Gradle's skill; the gradle-docs README loses the corpus paragraph. It reverses two decisions, which the user saw quoted: "The doctor proposes, from knowledge (2026-08-06)" in `skills/decisions.md` and "The corpus is built, not tracked (2026-07-28, built at build time 2026-08-02)" in `gradle-docs/decisions.md`. After the REPL item, since nothing waits on it.

## Report ignored tests the way the IDE does

[Builds](builds/README.md). From the earlier roadmap: "Investigate how tests with `@Ignore` are reported, compare with IDE." Today the tests view gives pass, fail and skip counts, and shows tests interrupted by a cancel as cancelled rather than skipped. Open: whether a test marked `@Ignore` (or JUnit 5's `@Disabled`) comes through as skipped, with or without the reason given in the annotation, and how that compares with the IDE's ignored state. It starts as an investigation; a change to what the tests view shows would need approval 1.

## Report test retries and flaky tests

[Builds](builds/README.md). From the earlier roadmap: "Support for test retry reporting and highlighting flaky tests." Open: how the attempts of one retried test (from the test-retry plugin or Develocity's retry) arrive through the Tooling API, how the summary counts a test that failed and then passed, and what marks it as flaky. A new behaviour in the tests view, so approval 1. Last, as it was on the earlier list.
