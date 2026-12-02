# Shipped Skills Update Checklist

Mechanics for editing `src/main/skills/` safely. Load before any edit in that tree (workflow step 6).

## How shipping works

- `zipSkills` (root `build.gradle.kts`) zips `src/main/skills/` into `build/generated/resources/skills/skills.zip`.
- That directory is a `main` resources source directory, so `skills.zip` ships inside the application; `install_gradle_skills` installs it into agents.
- Consequence: every edit under `src/main/skills/` ships with the next build/install. There is no separate publish step and no partial shipping.

## Edit rules

1. **Name matches directory.** Frontmatter `name:` must equal the skill directory name — enforced by `UpdateSkills.discoverSkills` (`src/main/kotlin/dev/rnett/gradle/mcp/UpdateSkills.kt`).
2. **Version bumps.** Bump frontmatter `metadata.version` (quoted semver string) for every material change: minor for substantive guidance/compatibility changes (the normal case during upgrade ingestion), patch for typo-level fixes, major only for a restructure that changes the skill's contract.
3. **Version-labelling.** Current-state facts get no version label — write them as plain guidance. Use `**Gradle N:**` / `as of N` anchors only for version-specific facts (deprecations, lifecycle status, version numbers, transitional behavior) and past notes; never `N+` future-labelled notes. Anchored notes age into past notes naturally, so no `N+` relabelling is ever needed.
4. **New references.** A new reference lives at `src/main/skills/<skill>/references/<name>.md`, is reachable through a real Markdown link from that skill's `SKILL.md` body, and the link text carries its load trigger (when to load it).
5. **`afterEvaluate` safety rule.** `SkillArtifactSafetyTest` scans every `*.md` under `src/main/skills/` (and only that tree): any mention of `afterEvaluate` must sit in a prohibition/avoidance context containing one of these exact markers — `prohibited`, ``Avoid `afterEvaluate``, `Don't Do This`, ``removes `afterEvaluate`` — or carry an explicit `afterEvaluate-justification:` block. Otherwise the test fails.

## When the skill inventory itself changes (rare — not part of normal upgrade ingestion)

Adding or removing a shipped skill requires all of:
1. `<dir>/SKILL.md` with frontmatter `name:` matching `<dir>`.
2. A curated entry in `UpdateSkills.DESCRIPTIONS` (the `linkedMapOf` in canonical portfolio order in `src/main/kotlin/dev/rnett/gradle/mcp/UpdateSkills.kt`). Both `update` and `verify` require the discovered skill directories to equal the `DESCRIPTIONS` key set exactly.
3. `./gradlew :updateSkillsList` — re-splices the rendered list into `docs/skills.md` between the exact markers `[//]: # (<<SKILLS_LIST_START>>)` and `[//]: # (<<SKILLS_LIST_END>>)` (exactly one of each must exist).
Editing an existing skill does not touch `DESCRIPTIONS` unless its one-line portfolio description is no longer accurate.

## Verification commands

- `./gradlew verifySkillsList` — `docs/skills.md` list sync + inventory match. NOT wired into `check`; run explicitly.
- `./gradlew :test --tests "dev.rnett.gradle.mcp.skills.SkillArtifactSafetyTest"` — the `afterEvaluate` gate (also runs under plain `test`).
- `./gradlew check` — full verification gate: `test`, `verifyToolsList`, and the `integrationTest` and `treeSitterTest` suites (all wired into `check`; it is not a unit-only gate).
- `./gradlew integrationTest` — when execution-layer code changed; known pre-existing failures to name, not hide: `JavaReplIntegrationTest.initializationError`, `KotlinReplIntegrationTest.basic execution works()`.
- `./gradlew :updateToolsList` — only if Kotlin tool metadata changed; never for skill-only edits.
