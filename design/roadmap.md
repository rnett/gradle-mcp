# Roadmap

Changes the maintainer has decided to build and that aren't built yet, in the order to build them. Ideas not yet decided stay under each feature's "where it's heading".

## Declarative Gradle

[Skills](skills/README.md). Agents should work well on declarative builds, and the skills should nudge developers towards Declarative Gradle as the preferred way to use Gradle: softly at first, since it's experimental, and more firmly as it matures. It waits on the release of Gradle 9.10, the first version with XDL, Declarative Gradle's current language, and fits the skills' ingest of that release.

Known, from the [research](research/declarative-gradle.md) of 2026-12-23, to be checked again at the start because this moves with every release:

- Nobody publishes declarative plugins for Java, Kotlin or Android yet, so such a build writes its own. Gradle advises XDL for new builds, a trial on a branch for existing ones, and waiting for teams that can't update at each release.
- The skills say nothing about it, so agents go by memory, which is mostly DCL, the language XDL replaced and Gradle 10 removes.
- After an edit to an `.xdl` or `.dcl` file alone, `inspect_dependencies` answers from the old report and says no build file changed (`src/main/kotlin/dev/rnett/gradle/mcp/dependencies/BuildFilesSnapshot.kt:27,84-86`). This change fixes that.
- `gradle_docs` has XDL's API reference but no guide. Gradle ships its own XDL skills in the distribution, matched to its version, which are the source to weigh first. The command that finds them, `--print-tools-path`, works only through the wrapper in a shell, against the skills' rule of running Gradle through the `gradle` tool.
- `using-gradle`'s advice on a build new to the agent, and the `projectRoot` parameter's description, name only the `.gradle` and `.gradle.kts` files (`src/main/skills/using-gradle/references/build-orientation.md:7-14`, `src/main/kotlin/dev/rnett/gradle/mcp/tools/GradleInputs.kt:10`).

Open: how strong the nudge is by then, and whether it reaches existing builds or only new ones; whether the skills point at Gradle's XDL skills or carry the guidance themselves. It likely needs the skills' requirements signed off, then approval 1. It builds on the direction in the skills' README.

## Serve the skills over MCP

[Skills](skills/README.md). Developers using Claude Code or opencode should get the Gradle skills from the server itself, always matching the version they run, with nothing to install or update. Installing stays for Codex, pi and Antigravity, which can't load skills from a server yet.

Known, from the [research](research/mcp-clients.md) of 2026-12-23, to be checked again at the start:

- Both clients name a served skill `<server>:<skill>`, so a developer who has already installed the skills would see each of the five twice, and twice the share of the skill listing. The note about out-of-date copies would also keep telling them to reinstall as those copies age.
- Claude Code asks the developer before loading a served skill unless it's in auto mode or a rule allows it, and doesn't offer served skills in `claude -p`, GitHub Actions or the Agent SDK.
- Twelve links in the skills' references point into another skill's folder (`../../<skill>/references/`). A client may read only a skill's own files, so those links would break when served.
- The SDK marks its support for serving skills experimental, so its API may change.
- The docs site still says the MCP working group is working on this (`docs/skills.md:29-32`), which this change rewrites.

Open: what happens to copies already installed, and what the out-of-date note says where skills are served; whether Claude Code needs the 2026-07-28 protocol to load them, which the server's HTTP mode doesn't offer as it's set up now; whether the server starts fast enough for Claude Code to notice that protocol over stdio.

It reverses the skills' "not this" line that they aren't served as MCP resources, and changes how developers get the skills, so it likely needs the skills' requirements signed off, then approval 1. It builds on the direction in the skills' README.
