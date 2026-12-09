# Agent Skills

<!-- 
NOTE: The descriptions in this file are intended for human users to understand what each skill provides. 
The authoritative, persuasive descriptions used by AI agents are found in the `SKILL.md` files themselves.
-->

Agent Skills are markdown files that provide context, instructions, and examples for an AI agent on how to use specific sets of tools effectively. They help the agent understand the best practices, common workflows, and troubleshooting
steps for the tools provided by the Gradle MCP server.

## How to Include Skills in Your Project

Agent skills should be installed into a directory where your calling agent can find and use them (e.g., its `.claudemdc` directory for Claude, or a specific skills directory).

### Recommended: Using the `install_gradle_skills` Tool

The easiest way to include these skills is by using the `install_gradle_skills` tool provided by this MCP server.
Simply tell your agent to do so.

### Alternative: Using Context7's Skills Registry

If you prefer using an external registry and CLI, you can use the **[Context7 Skills Registry](https://context7.com/skills)**.
Context7 provides a dedicated registry and CLI for discovering, installing, and managing MCP skills from GitHub repositories.

To install the Gradle MCP skills using the Context7 CLI:

```shell
npx ctx7 skills install /rnett/gradle-mcp --all
```

For more information, see the [Context7 Skills documentation](https://context7.com/docs/skills).

### Manual Inclusion

Alternatively, you can manually include the `SKILL.md` files from the `src/main/skills/` directory in your project's documentation or context folder (e.g., `.claudemdc` for Claude or similar directories for other agents).

We recommend pointing your agent to the [GitHub repository](https://github.com/rnett/gradle-mcp/tree/main/src/main/skills) if it has web browsing capabilities, or copying the relevant `SKILL.md` files into your project root.

### Future distribution: MCP server

The MCP spec working group is working on adding support for distributing agent skills as part of an MCP server.
Once that is available, we will use it to distribute our skills.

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
