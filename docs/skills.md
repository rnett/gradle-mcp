# Agent Skills

<!-- 
NOTE: The descriptions in this file are intended for human users to understand what each skill provides. 
The authoritative, persuasive descriptions used by AI agents are found in the `SKILL.md` files themselves.
-->

Agent Skills are markdown files that provide context, instructions, and examples for an AI agent on how to use specific sets of tools effectively. They help the agent understand the best practices, common workflows, and troubleshooting
steps for the tools provided by the Gradle MCP server.

## Getting the Skills

There are two ways to get the skills, and you can use both:

- **From the server.** An agent that loads skills from MCP servers gets them from this one with nothing to install, listed under the server's name, such as `gradle:using-gradle`. They always match the server you run.
- **As installed copies** in the skills directory your agent reads. This works in every agent that loads skills.

Which one you need depends on your agent:

| Agent | What to do |
|---|---|
| opencode 2.6.0 or later | Nothing: the skills come from the server. |
| Claude Code 2.1.353 or later, starting the server itself | Nothing for interactive sessions where the server starts within about 3 seconds. Install copies if you want the skills every time, scripted runs and CI included. |
| Claude Code, connecting to a server you run with the `server` argument | Install copies: Claude Code doesn't load skills from this server over HTTP yet. |
| Codex, pi, Antigravity and other agents | Install copies. |

Claude Code's documentation lists [where skills from MCP servers aren't supported](https://code.claude.com/docs/en/mcp#where-mcp-skills-are-supported).

Claude Code can also go up to 7 days without noticing that a server it starts itself now offers skills, which you're most likely to see after upgrading this server from an earlier release. Set the environment variable `MCP_PROTOCOL_NEGOTIATION` to `auto` to make Claude Code ask the server at every start.

## Installing Copies

Installed skills go in the skills directory your agent reads: `.claude/skills/` (or `~/.claude/skills/`) for Claude Code, and `.agents/skills/` for Codex, opencode, pi and Antigravity.

### Recommended: Using the `install_gradle_skills` Tool

The easiest way to install the skills is the `install_gradle_skills` tool provided by this MCP server.
Simply tell your agent to do so.

### Copying the Skills by Hand

To install the skills without the tool, download the source of the [latest release](https://github.com/rnett/gradle-mcp/releases/latest) and copy every folder under `src/main/skills/` into your agent's skills directory.
Copy each skill as a whole folder, with its `references/` folder, so the files the skill links to are there when the agent reads it.

Copy all five skills, not just the ones you want: the Gradle skills send the agent to each other by name.

### Updating Copies

A copy doesn't update itself when the server does. To replace it with the skills that match your server, ask your agent to run `install_gradle_skills`. When copies in an agent's usual skills directories are older than the server's, a tool result says so once a session, naming the directory. If your agent also gets the skills from the server, it asks you whether to update the copies or delete them.

### Removing Copies

If nothing needs the copies any more, ask your agent to remove them, or delete the five skill folders yourself. Check first that no other agent reads the same directory, and that you don't need the skills in scripted runs or in sessions that don't get them from the server.

## Using Both

An agent that loads the skills from the server and also finds installed copies lists each skill twice. You can hide one set. Both rules below assume the server is named `gradle` in your MCP configuration.

In opencode, to hide copies you keep for another agent and leave the server's skills, deny the five plain names in `opencode.jsonc`. The last matching rule wins, so put these after any rule that allows skills more broadly:

```jsonc
{
  "permissions": [
    { "action": "skill", "resource": "using-gradle", "effect": "deny" },
    { "action": "skill", "resource": "authoring-gradle-builds", "effect": "deny" },
    { "action": "skill", "resource": "advanced-gradle-dependencies", "effect": "deny" },
    { "action": "skill", "resource": "interacting-with-project-runtime", "effect": "deny" },
    { "action": "skill", "resource": "verifying-compose-ui", "effect": "deny" }
  ]
}
```

In Claude Code, to use only the copies, deny the server's skills in your `settings.json`. Its tools keep working:

```json
{
  "permissions": {
    "deny": ["Skill(mcp__gradle__*)"]
  }
}
```

## Included Skills

The following skills are included in the `src/main/skills/` directory of the repository:

[//]: # (<<SKILLS_LIST_START>>)

* **[using-gradle](https://github.com/rnett/gradle-mcp/blob/main/src/main/skills/using-gradle/SKILL.md)**: Runs and diagnoses existing Gradle builds through the Gradle MCP tools, covering running tasks and tests, build and test failures, tests that fail only on CI, slow or flaky builds, build scans, configuration cache problems, daemon and JDK issues, dependency trees and updates, one-line version bumps, and Gradle docs and dependency sources. Use authoring-gradle-builds to change build files and advanced-gradle-dependencies for variant or resolution problems.
* **[authoring-gradle-builds](https://github.com/rnett/gradle-mcp/blob/main/src/main/skills/authoring-gradle-builds/SKILL.md)**: Writes and changes Gradle build logic, covering build scripts, settings, new modules, convention plugins, version catalogs, toolchains, custom tasks, test setup, publishing, CI, enabling build or configuration caches, wrapper upgrades and deprecation fixes. Use using-gradle to run or diagnose a build without changing it and advanced-gradle-dependencies for resolution rules.
* **[advanced-gradle-dependencies](https://github.com/rnett/gradle-mcp/blob/main/src/main/skills/advanced-gradle-dependencies/SKILL.md)**: Diagnoses and fixes hard Gradle dependency problems, covering no matching variant, attribute and capability conflicts, dependency verification and verification-metadata.xml, substitution and composite builds, component metadata rules, locking, repository content filtering, why a version was selected and who depends on a library. Use using-gradle for everyday dependency trees and updates, authoring-gradle-builds for ordinary declarations.
* **[interacting-with-project-runtime](https://github.com/rnett/gradle-mcp/blob/main/src/main/skills/interacting-with-project-runtime/SKILL.md)**: Runs Kotlin snippets against a project's own classes and dependencies in a REPL session, to see what code actually does at runtime, such as calling a function on real input, inspecting state, trying a library API or prototyping logic. Use verifying-compose-ui to render Compose UI, and read the source instead when only an API's shape matters.
* **[verifying-compose-ui](https://github.com/rnett/gradle-mcp/blob/main/src/main/skills/verifying-compose-ui/SKILL.md)**: Checks Compose UI from a project's JVM or desktop source sets through the Kotlin REPL, rendering a screen or composable at a chosen size and density, cropping details, finding missing labels, focus order and truncated text in the semantics tree, driving keyboard, mouse and animation timing, and measuring contrast and alignment. Use interacting-with-project-runtime for non-visual code and the project's own screenshot tests for regression baselines.

[//]: # (<<SKILLS_LIST_END>>)

## Gradle's Own Skills

Gradle publishes its own skills at [gradle/gradle-skills](https://github.com/gradle/gradle-skills); install them from there. Its `gradle-best-practices` skill audits a build against Gradle's best practices, which these skills leave to it. Its `gradle-wrapper-upgrade` skill acts only in a POSIX shell, while `authoring-gradle-builds` upgrades the wrapper through the `gradle` tool on any OS.
