# Gradle MCP server

An MCP server that lets AI agents work with Gradle builds the way a developer at an IDE would: run builds and read their results, see the resolved dependency graph, read and search the source of dependencies, the JDK and Gradle itself, look things up in the Gradle docs for the right Gradle version, and run code against the project's classes. It also ships agent skills that teach agents how to do Gradle work well with these tools.

It isn't a CI system, a build-file editor, or a general code search engine. It works on a project on the same machine as the agent, and it is never meant to be reachable from the internet.

## Who uses it

The tools are used by **AI agents**, which are the only consumers of the tool names, parameters and output. The **developer** whose project the agent is working on installs the server once, points their MCP client at it, and from then on talks to the agent rather than to the server. The **maintainer** of this repository keeps the tools and the shipped skills current with new Gradle releases.

An agent meets the server in a few modes:

- **Mid-task checks.** Run the tests, see what failed, fix it, run them again. Speed and small, focused output matter most.
- **Long-running work.** A dev server or a long build runs in the background while the agent does other things and checks back.
- **Research sittings.** Reading a library's API, chasing why a version was selected, or finding how Gradle implements something. Many calls in a row against the same project, where the first call may be slow and every later one has to be quick.
- **Build-definition work.** Changing build files with the Gradle docs and best practices for the project's own Gradle version at hand.

## Principles

- **Agents are the users, so the tool text is the interface.** Tool and parameter descriptions say when to use a tool and what to use instead. Output is compact, paged and filterable, because an agent pays for every token it reads.
- **Route Gradle work through the tools, not the shell.** Structured results, progress and queryable history are what the server adds over `./gradlew`.
- **Right for this project over generally right.** Docs follow the project's Gradle version, sources follow the project's resolved dependencies and JDK, and builds run on the JVM the project asks for.
- **Fail loudly over degrading quietly.** A cancelled dependency report, an unresolvable doc fragment or a lock that can't be taken returns an error the agent can act on, never a silently partial result or a hang.
- **Trust the local caller.** Inputs such as regexes are trusted; the server runs on the developer's machine for their agent.

## Things and words

- **Project root**: the directory holding the Gradle build. Every call takes one, or falls back to `GRADLE_MCP_PROJECT_ROOT`.
- **Project path**: a Gradle project inside the build, like `:app`. **Configuration** and **source set** narrow it further; `:buildscript` is the virtual source set for a project's plugins.
- **Build ID**: what a build run through the server is known by. Agents use it to wait for, query or stop that build.
- **Coordinates**: `group:name:version[:variant]`, the string dependency filters match against with a regex.
- **Scope**: the project, configuration, source set or Gradle's own source that a source read or search runs over.
- **Declaration, full-text and glob search**: searching sources by symbol name, by text, or by file path.
- **Wrapper version** and **latest stable**: the Gradle version a project builds with, and the newest Gradle release. Docs default to the first and fall back to the second.
- **Skill**: a shipped guide that teaches an agent a Gradle workflow. The **best-practices corpus** is the Gradle best-practices docs, converted at build time and shipped inside a skill. The **doctor** is the build health assessment in the authoring skill.
- **REPL session**: a running Kotlin process with a project source set's classpath.

## Features

- [Server](server/README.md): installing, connecting and configuring the server, and the conventions every tool shares.
- [Builds](builds/README.md): running Gradle commands, watching progress, and reading tasks, tests, failures and console output afterwards.
- [Dependencies](dependencies/README.md): the resolved dependency graph, why a version was chosen, who depends on what, and what can be upgraded.
- [Dependency sources](dependency-sources/README.md): reading and searching the source of dependencies, plugins, the JDK and Gradle.
- [Gradle docs](gradle-docs/README.md): searching and reading the official Gradle documentation for the project's Gradle version.
- [Project runtime](project-runtime/README.md): running Kotlin against the project's classes, including rendering Compose UI.
- [Skills](skills/README.md): the agent skills the server ships and installs.

## Where it's heading

Each feature's README says where that feature is heading. The maintainer ranks the next steps across all features in one order: an item marked "step N" is the Nth nearest, and unmarked items are further out, in no order. Steps 1 to 4 are in [dependency sources](dependency-sources/README.md), 6 and 10 in [project runtime](project-runtime/README.md), 7 in [skills](skills/README.md), and 8, 9 and 11 in [builds](builds/README.md). When a step ships, it leaves its feature's list and the gap in the numbers stays.

Step 5 belongs to no feature: a faster test suite for this repository that doesn't orphan Gradle daemons. Daemon sharing, a short idle timeout, and keeping each test JVM's daemons until it exits, instead of losing them whenever a test closes its provider, have shipped; JDK-source indexing was one suspected cause of the slowness. The slowest unit-test class, `ReplEnvironmentServiceTest`, spends its time in the builds themselves, not in starting daemons.

## Decisions

- **No backward compatibility for tools** (2026-05-01). Tool names, parameters and output change freely, with no aliases or deprecation period. Gains: tools stay shaped for how agents use them now, with no compatibility shims. Costs: a client or prompt that hard-codes an old name breaks. Rejected: deprecating before removal, because agents read the current descriptions on every session and keep no memory of old ones.
- **Stateless offset and limit paging** (2026-03-05). Every tool with large output takes `offset` and `limit`, re-runs the query for the requested window, and ends with the range, the total and the next offset. Gains: one paging shape across tools, and no server-side cursor state. Costs: deep pages re-run the query. Rejected: Lucene `searchAfter` cursors, which need state from the previous call.
- **Tool descriptions steer, briefly** (2026-05-01). Each description says what the tool is for, when to use it instead of the obvious alternative (shell, grep, web search), and which tool to use next, in a few sentences. Gains: agents pick the right tool without trial calls. Costs: descriptions must be re-checked whenever a neighbouring tool changes. Rejected: long, exhaustive descriptions (2026-03-25), which agents skim and clients truncate.
