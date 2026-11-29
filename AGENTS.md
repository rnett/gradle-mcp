# Gradle MCP Project Memory

This repository contains a Model Context Protocol (MCP) server providing deep, programmatic access to Gradle build systems.

Before changing a feature, read `design/README.md` and the feature's folder (`design/<feature>/`), and its parent's folder when it's a sub-feature; read `design/invariants.md` before changing code.

## Primacy Zone: Fundamental Mandates

1. **Security & Secrets**: NEVER log, print, or commit API keys, secrets, or .env contents.
2. **Source Control**: NEVER create commits or push unless explicitly instructed.
3. **Tool Preference**: ALWAYS prefer Gradle MCP tools (`gradle`, `query_build`, etc.) over raw shell execution.
4. **Verification**: NO WORK IS COMPLETE WITHOUT TESTS. Use `test` for most changes; `check` or `integrationTest` for wider impacts. See the Tests section of [design/invariants.md](design/invariants.md).
5. **Tool Metadata**: After modifying tool source, MUST run `./gradlew :updateToolsList` to sync documentation.
6. **Isolated Contexts**: NEVER use Koin's global context (`startKoin`). ALWAYS use local isolated contexts.
7. **JBang Catalog**: We maintain a catalog at `https://github.com/rnett/jbang-catalog` for easy execution.
8. **No Backwards Compatability:** The only consumers of MCP servers like this one are AI agents, which live entirely in the moment and do not care about backwards compatability of tools.

---

## Build & Test Commands

- **Build All**: `./gradlew build`
- **Run Fast Tests**: `./gradlew test` (Targeted testing preferred).
- **Run All Tests**: `./gradlew test integrationTest`
- **Quality Check**: `./gradlew check` (Linting + All tests)
- **Update Tools**: `./gradlew :updateToolsList` (Mandatory after metadata changes)
- **Release**: when asked to release a version, follow [RELEASING.md](RELEASING.md).

---

## Misc Tips

- We use Kotlin's Context Parameters feature. Look it up if you are unsure how to use it. IT IS DIFFERENT FROM CONTEXT RECEIVERS, which it replaced.

---

## Build Verification

- **Last verified**: `2026-08-06` — `./gradlew check verifySkillsList` — BUILD SUCCESSFUL (604 tests: 602 passed, 2 skipped, 0 failed; 31 actionable tasks: 31 executed)
- **Context**: Gradle 9.7.0 upgrade ingestion (9.6.1 → 9.7.0): impact ledger applied; shipped skills updated and version-bumped; best-practices corpus regenerated; isolated-projects init-script limitation deferred per user to reports/isolated-projects-compatibility.md
