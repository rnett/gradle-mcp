# Skills

The agent skills the server ships: guides that teach an agent how to do Gradle work well with these tools, loaded by the agent when its task matches. They carry the judgment the tools can't, such as which tool to use first, what never to do to a build, and how current Gradle wants things written. The tool is `install_gradle_skills`.

## What it does

Five skills ship with the server, split by what the agent is doing:

- **`using-gradle`**: operating and diagnosing an existing build: running tasks and tests, reading results, triaging failures (problems report first), researching docs and sources, and one-line dependency edits.
- **`authoring-gradle-builds`**: changing the build definition: modules and settings, convention plugins, dependencies and catalogs, toolchains, custom tasks, publishing and CI. It holds the best-practices corpus for the server's Gradle version and the **doctor**, a build health assessment.
- **`advanced-gradle-dependencies`**: diagnosing, then fixing, hard dependency problems: variant selection, verification metadata, substitution and composite builds, repository governance, why a version was chosen, and what depends on what.
- **`interacting-with-project-runtime`**: running code against the project's classes with the [REPL](../project-runtime/README.md).
- **`verifying-compose-ui`**: rendering Compose UI through the REPL and checking it visually.

Each skill's description, which agents see before loading it, says in a sentence or two when to use it and names the neighbouring skill to use instead; the full list of triggers is in the body. Skills send agents to Gradle documentation as `gradle_docs` calls, never as URLs, and every topic with relevant Gradle docs carries such a pointer.

The doctor reviews a build's health against the corpus and Gradle's current guidance. It reads the build statically first, runs probes only where reading can't decide, and proposes fixes; it applies none without the developer's approval, and it doesn't review build logic as code.

`install_gradle_skills` extracts the bundled skills into the directory the agent names, first removing older copies of these skills (found by the author marker in their front matter) unless told not to. Developers can also copy them by hand or install them from the Context7 registry. The docs site lists the skills from the same descriptions the build checks.

For the maintainer, each Gradle release is ingested with a repository-local skill (`.junie/skills/ingest-gradle-upgrade`): upgrade the wrapper, rebuild the corpus, review what changed, update the shipped skills and bump their versions.

## Not this

- No automated check of documentation-link coverage or liveness. Links are reviewed by hand.
- Not served as MCP resources or prompts. Skills reach agents as files.
- Skills don't duplicate tool reference. Exact parameters live in the tool descriptions.

## Where it's heading

- Step 7: more skills.
- Distributing skills through the MCP server itself, which the docs site lists as future work.

## Notes

- The authoring skill's body still calls the corpus optional background reading, while its doctor reference treats the corpus as its primary source.
- The skill list check (`verifySkillsList`) isn't part of `check`, so a skill whose name or description breaks the rules passes CI.
