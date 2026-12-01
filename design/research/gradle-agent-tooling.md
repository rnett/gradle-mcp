# Gradle tooling for agents, late 2026

What Gradle, Develocity, JetBrains and others ship for agents, and what Gradle itself changed, as it bears on this server and its skills. Gathered 2026-11-30.

## From Gradle and Develocity

- **Official skills.** [gradle/gradle-skills](https://github.com/gradle/gradle-skills) (Apache-2.0 with no NOTICE file; plugin 1.1.0 released 2026-10-21) ships two Agent Skills, read 2026-11-30:
  - `gradle-best-practices` (1.0.1) "Audits a build against the official Gradle best practices and reports what it finds, ordered by impact. Ask it to, and it applies the fixes." Its catalog is hand-curated from the best-practices pages: 48 entries with detection recipes, editorial severity bands and Don't/Do fixes, about 100 KB, pinned to the 9.9.0 nightly docs and refreshed by hand per Gradle release. It reads only from disk and runs nothing unless verifying a fix. Its description triggers on "check my build", "gradle health check", "modernize my build" and build-quality concerns such as dependency management and build performance. Its [1.0.1 evals](https://github.com/gradle/gradle-skills/blob/main/evals/gradle-best-practices/gradle-best-practices-1.0.1.md) (n = 1 per arm, 51 checks) raise DeepSeek V4 Pro from 29 to 50, GPT-5.6 Luna from 26 to 46 and Opus 5.5 from 44 to 49, at 1.3 to 1.8 times the output tokens.
  - `gradle-wrapper-upgrade` (1.1.0) upgrades an existing wrapper through `./gradlew wrapper` in the shell, pins the distribution checksum, and rolls back if the build no longer configures. Acting needs a POSIX shell; in native cmd or PowerShell it only prints the commands.
  - Distribution: the Claude Code plugin marketplace, `npx skills add gradle/gradle-skills`, and an Agent Plugins manifest. Of these, only Claude Code plugins can declare a dependency on another plugin; the Agent Skills format, Agent Plugins, Codex skills and MCP's skills extension have no way for one skill package to require or recommend another.
  - Gradle's [announcement](https://blog.gradle.org/introducing-gradle-skills) (2026-09-30) says a configuration-cache fix skill "is already being tested", and that once its docs are reliably retrievable by agents, `gradle-best-practices` "can point at the live docs again instead of carrying its own copy of the catalog".
- **No official Gradle Build Tool MCP server.** Gradle's ["Gradle is Going Agentic"](https://blog.gradle.org/gradle-is-going-agentic) (2026-08-19) puts its effort into skills and build features for agents, and moves configuration cache by default from Gradle 10 to 11 to make room.
- **Develocity MCP server**, generally available, read-only, at `<develocity-url>/mcp`: build views, console and test output paged, failure grouping, build comparison ([2026.2](https://develocity.ai/releases/2026.2), [2026.3](https://develocity.ai/releases/2026.3)). Develocity 2026.3 also ships four agent skills built on it.
- **Docs for machines.** [docs.gradle.org/llms.txt](https://docs.gradle.org/llms.txt) and `llms-full.txt` are live, and since [Gradle 9.9.0](https://docs.gradle.org/9.9.0/release-notes.html) every user-manual page is also served as Markdown (a `.md` suffix or `Accept: text/markdown`). Older releases have no Markdown pages.

## Gradle releases that touch this server

- Latest stable is 9.9.3 (2026-11-27).
- 9.9.0 replaced the problems report's group hierarchy and removed the old group ids, which its notes say affects Tooling API consumers that match on them.
- 9.6.0 added `--non-interactive`, described as useful for "AI agents"; 9.4.0 added test key-value metadata and file attachments as Tooling API events. No JSON test report exists.

## Others

- JetBrains' built-in IntelliJ MCP server exposes no Gradle tasks or sync ([help](https://www.jetbrains.com/help/idea/mcp-server.html)). Its `read_file` can read and decompile sources inside jars.
- [IlyaGulya/gradle-mcp-server](https://github.com/IlyaGulya/gradle-mcp-server), the most-starred earlier Gradle MCP server, is archived with "Please use gradle-mcp instead", linking here. The most active comparable project is [nise-nabe/gradle-tapi-mcp-server](https://github.com/nise-nabe/gradle-tapi-mcp-server), Tooling API based, with a dependency-sources module.

## ORT as a base for fetching sources

[ORT](https://github.com/oss-review-toolkit/ort) (99.3.0, 2026-11-27) is active, but as a compliance pipeline: its downloader tries the project's VCS before source jars by default, it has no code search index, and its `GradleInspector` carries `TODO`s for authenticating to private repositories and for Kotlin Multiplatform targets beyond `jvm` (`plugins/package-managers/gradle-inspector/src/main/kotlin/GradleDependencyHandler.kt`). Its analyzer assumes a project builds in one step with no custom configuration. This server resolves sources through the project's own Gradle build, which brings the project's repository credentials and its Multiplatform variants.
