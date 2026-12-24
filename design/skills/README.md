# Skills

The agent skills the server ships: guides that teach an agent how to do Gradle work well with these tools, loaded by the agent when its task matches. They carry the judgment the tools can't, such as which tool to use first, what never to do to a build, and how current Gradle wants things written. The tool is `install_gradle_skills`.

## Who uses it

The **agent** meets the skills in two ways. At the start of every session it sees only each skill's name and description, in a listing shared with every other skill the developer has installed, and decides from that alone whether one fits its task. Once it loads a skill, mid-task, it reads the body and then only the references for the problem in hand: a failing build to triage, a module to add, a variant conflict to untangle.

The **developer** gets the skills in one of two ways, and can use both. In an agent that loads skills from an MCP server they come with this one, with nothing to install. Everywhere else the developer installs them once, usually by asking their agent to right after setting up the server, and rarely thinks about them again: Codex, pi and Antigravity can't load skills from a server yet, and Claude Code doesn't in scripted runs and CI, or in a session where it didn't pick them up from the server. Some copy them by hand instead, and some install Gradle's own skills beside them.

The **maintainer** keeps the skills right as Gradle moves on. Renovate bumps the wrapper on its own, and the skills catch up when the maintainer runs an ingest over the releases since the last one. A bump to a new Gradle minor waits for that ingest, with its pull request failing and assigned to the maintainer, while patch bumps merge on their own. Between ingests, the maintainer corrects a passage when an agent is seen following it into a mistake.

## Principles

- **Only what an agent would get wrong.** A capable model already knows most of Gradle, so a skill carries the judgment it lacks (which tool first, what never to do to a build, what changed in recent releases) and sends it to the docs for the rest. That keeps a skill short enough to read mid-task, at the cost of leaving out topics an agent already handles well.
- **Progressive discovery of the Gradle docs.** The skills are a path into the docs that narrows as the task does: the listing leads to a skill, the skill to a reference, and each topic to the docs page that covers it, read through the server for the project's version. An agent reaches the right page without searching for it, at the cost of a call for each page it reads.

## User requirements

- From the skill listing alone, an agent can tell which skill fits what it's about to do, and which neighbour to use instead.
- With a skill loaded, an agent avoids the Gradle mistakes it would otherwise make: reaching for the shell instead of the tools, doing something to a build it can't take back, or writing a build the way an older Gradle wanted.
- What a skill tells an agent holds for the project's own Gradle version, and where an older wrapper changes what to run, the skill says so.
- Wherever a topic has Gradle docs worth reading, the skill leads the agent to the page, through the server and for the project's Gradle version wherever that version has the page.
- An agent that loads skills from an MCP server gets them from this one with nothing to install, and they are always that server's own, so a release leaves nothing to update.
- The developer installs or updates all the skills with one request to their agent and gets the skills that match the server they run. An update removes skills that no longer ship and leaves every skill of the developer's own untouched.
- An agent can tell whether the skills it has installed are older than the server's, and reinstall them when they are.
- When installed copies have fallen behind and the agent gets the skills from the server too, the developer can have the copies removed instead of updated, with one request. None is removed without their say, and they are told first what else may rely on the copies: another agent that reads the same directory, a scripted run, or a session that doesn't pick up the server's skills.
- A developer who keeps copies for one agent can stop another that reads the same directory from listing each skill twice.
- A skill is whole, references included, whichever way it reaches the agent, and the links in it work.
- After a Gradle release, the maintainer can find what in the shipped skills that release made wrong.
- The maintainer learns from the build or CI, not from memory, when a Gradle minor release is still waiting for its ingest.

## Non-functional requirements

- **Any agent that loads skills.** The skills work in every coding agent that loads Agent Skills, from a directory or from the server, and rely on nothing in the format that only some of them read.
- **A small share of the listing.** All five descriptions together take a small share of the skill listing, so in agents that cap it the developer's own skills keep their descriptions too ([research](../research/agent-skills-clients.md)).
- **Any operating system.** Every step a skill asks for works the same on Windows as on Linux and macOS.
- **Current with Gradle.** The shipped skills catch up with each Gradle minor release before the next server release. Patch releases need no ingest.

## Things and words

- **Skill listing**: the name and description of every installed skill, which an agent sees before it loads any of them. Until a skill is loaded, its description is all the agent knows of it.
- **Reference**: a file beside a skill's body that the agent reads only when its topic comes up.
- **Author marker**: the line in each skill's front matter naming this repository, by which an install recognises our copies.
- **Served skill** and **installed copy**: a skill the agent loads from the running server, listed under the name the developer gave the server, such as `gradle:using-gradle`, and one that sits as files in an agent's skills directory.
- **Ingest**: the maintainer's pass over a Gradle release, bringing the shipped skills in line with it.

## What it does

Five skills ship with the server, split by what the agent is doing:

- **`using-gradle`**: operating and diagnosing an existing build: running tasks and tests, reading results, triaging failures (problems report first), researching docs and sources, and one-line dependency edits.
- **`authoring-gradle-builds`**: changing the build definition: modules and settings, convention plugins, dependencies and catalogs, toolchains, custom tasks, publishing and CI.
- **`advanced-gradle-dependencies`**: diagnosing, then fixing, hard dependency problems: variant selection, verification metadata, substitution and composite builds, repository governance, why a version was chosen, and what depends on what.
- **`interacting-with-project-runtime`**: running code against the project's classes with the [REPL](../project-runtime/README.md).
- **`verifying-compose-ui`**: checking Compose UI through the REPL: rendering a screen and its states at a chosen size and density, reading detail from crops and the semantics tree, driving it with keys, pointer and clock, and measuring contrast and alignment.

Each skill's description, which agents see before loading it, says what the skill does in the words a request for it would contain and names the neighbouring skills to use instead. Skills send agents to Gradle documentation as `gradle_docs` calls, never as URLs, and every topic with relevant Gradle docs carries such a pointer.

Auditing a build against Gradle's best practices is Gradle's own `gradle-best-practices` skill, from [gradle/gradle-skills](https://github.com/gradle/gradle-skills). The README and docs suggest installing Gradle's skills beside these, and note that the other one, `gradle-wrapper-upgrade`, acts only in a POSIX shell. Where the authoring skill gives a practice's reason, it points at that practice's section in `gradle_docs`, read at the latest Gradle release, since older releases lack these pages or name their sections differently. Without Gradle's skill installed, "check my build" gets the agent's own review.

Upgrading the wrapper stays in the authoring skill, through the `wrapper` task in the `gradle` tool, and pins the new distribution's checksum.

The server offers all five itself, through MCP's skills extension. An agent whose client loads skills from servers lists them under the server's name, with nothing to install, and always gets the running server's version. Only Claude Code and opencode load skills this way now, so installing stays for every agent.

`install_gradle_skills` extracts the bundled skills into the directory the agent names, first removing older copies of these skills (found by the author marker in their front matter) unless told not to. Developers can also copy them by hand: the docs have them copy all five skill folders whole, references included, from the latest release into their agent's skills directory. The docs site lists the skills from the same descriptions the build checks.

Installed copies don't update with the server, so the server watches for them falling behind. It looks in the skills directories the targeted agents read, at user level and in the call's project, and when one holds copies of these skills older than its own, judged by each skill's version, the first result of the session that can see that directory ends with a note naming it and the call that updates it. It says so once a session and stays quiet about copies newer than its own, so a server held on an older release never sends an agent to downgrade them. The README, the docs and the tool's description tell developers to install with `install_gradle_skills` and to run it again after the server updates, and say a result will also tell them when the copies are older.

The same note tells an agent that has the server's skills as well to ask the developer before touching the copies: update them, or delete them, given what else may use them. The agent deletes them itself, knowing ours by the author marker. For a developer who keeps copies for another agent, the docs show how to hide them from opencode, and how to have Claude Code use only the copies.

For the maintainer, each Gradle minor release is ingested by hand: review what changed since the last ingest, update the shipped skills and bump their versions, while Renovate upgrades the wrapper. The build records the last Gradle minor the skills were ingested for, and fails while the wrapper is on a newer one, so an ingest raises the record as it lands.

## Not this

- No automated check of documentation-link coverage or liveness. Links are reviewed by hand.
- Not offered as MCP prompts. Skills reach agents as files, or from the server in clients that load skills that way.
- Skills don't duplicate tool reference. Exact parameters live in the tool descriptions.
- Not a Gradle textbook. What a capable model already knows about Gradle stays out; a skill carries what an agent gets wrong and points at the docs for the rest.
- No build audits. Auditing a build against Gradle's best practices is Gradle's `gradle-best-practices` skill, which we suggest rather than ship, vendor or fetch at install.
- Not for keeping a developer's own edits to installed copies. An update replaces our copies as shipped.
- No UI review workflow or UI tests. The Compose skill checks a screen and keeps its renders when the developer wants them; how renders are reviewed, and flow tests or screenshot baselines in the project, are the developer's own.

## Where it's heading

- Installing the skills becomes unnecessary as more agents can load them from the MCP server: Codex, pi and Antigravity can't yet, and Claude Code doesn't in some places, such as scripted runs ([research](../research/mcp-clients.md)). Until they all can, both ways are supported.
- Nudging developers towards Declarative Gradle, which will become the preferred way to use Gradle: softly while it's experimental, more firmly as it matures. Gradle means to commit to its foundations in Gradle 10.0, early in 2027, and ready-made plugins for Java, Kotlin and Android builds are planned during 2027 ([research](../research/declarative-gradle.md)). The first step is on the [roadmap](../roadmap.md).
