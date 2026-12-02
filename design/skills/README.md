# Skills

The agent skills the server ships: guides that teach an agent how to do Gradle work well with these tools, loaded by the agent when its task matches. They carry the judgment the tools can't, such as which tool to use first, what never to do to a build, and how current Gradle wants things written. The tool is `install_gradle_skills`.

## What it does

Five skills ship with the server, split by what the agent is doing:

- **`using-gradle`**: operating and diagnosing an existing build: running tasks and tests, reading results, triaging failures (problems report first), researching docs and sources, and one-line dependency edits.
- **`authoring-gradle-builds`**: changing the build definition: modules and settings, convention plugins, dependencies and catalogs, toolchains, custom tasks, publishing and CI.
- **`advanced-gradle-dependencies`**: diagnosing, then fixing, hard dependency problems: variant selection, verification metadata, substitution and composite builds, repository governance, why a version was chosen, and what depends on what.
- **`interacting-with-project-runtime`**: running code against the project's classes with the [REPL](../project-runtime/README.md).
- **`verifying-compose-ui`**: rendering Compose UI through the REPL and checking it visually.

Each skill's description, which agents see before loading it, says what the skill does in the words a request for it would contain and names the neighbouring skills to use instead. Skills send agents to Gradle documentation as `gradle_docs` calls, never as URLs, and every topic with relevant Gradle docs carries such a pointer.

Auditing a build against Gradle's best practices is Gradle's own `gradle-best-practices` skill, from [gradle/gradle-skills](https://github.com/gradle/gradle-skills). The README and docs suggest installing Gradle's skills beside these, and note that the other one, `gradle-wrapper-upgrade`, acts only in a POSIX shell. Where the authoring skill gives a practice's reason, it points at that practice's section in `gradle_docs`, read at the latest Gradle release, since older releases lack these pages or name their sections differently. Without Gradle's skill installed, "check my build" gets the agent's own review.

Upgrading the wrapper stays in the authoring skill, through the `wrapper` task in the `gradle` tool, and pins the new distribution's checksum.

`install_gradle_skills` extracts the bundled skills into the directory the agent names, first removing older copies of these skills (found by the author marker in their front matter) unless told not to. Developers can also copy them by hand or install them from the Context7 registry. The docs site lists the skills from the same descriptions the build checks.

For the maintainer, each Gradle release is ingested with a repository-local skill (`.junie/skills/ingest-gradle-upgrade`): upgrade the wrapper, review what changed, update the shipped skills and bump their versions.

## Not this

- No automated check of documentation-link coverage or liveness. Links are reviewed by hand.
- Not served as MCP resources or prompts. Skills reach agents as files.
- Skills don't duplicate tool reference. Exact parameters live in the tool descriptions.
- Not a Gradle textbook. What a capable model already knows about Gradle stays out; a skill carries what an agent gets wrong and points at the docs for the rest.
- No build audits. Auditing a build against Gradle's best practices is Gradle's `gradle-best-practices` skill, which we suggest rather than ship, vendor or fetch at install.

## Where it's heading

- Distributing skills through the MCP server itself, which the docs site lists as future work. MCP's skills extension, in beta, now allows it; it waits on the Kotlin SDK supporting the extension ([research](../research/mcp-clients.md)).

## Notes
