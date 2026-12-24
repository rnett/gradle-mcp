# Gradle MCP server

An MCP server that lets AI agents work with Gradle builds the way a developer at an IDE would: run builds and read their results, see the resolved dependency graph, read and search the source of dependencies, the JDK and Gradle itself, look things up in the Gradle docs for the right Gradle version, and run code against the project's classes. It also ships agent skills that teach agents how to do Gradle work well with these tools.

It isn't a CI system, a build-file editor, or a general code search engine.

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

## User requirements

- An agent can tell from a tool's description when to use it rather than the shell or a web search, and from each result what to call next, without trial calls.
- An agent gets what it asked for and no more, and can always reach the rest: a narrower filter, the next page, one item expanded, or the whole text in a file.
- An agent's answers are for the project in front of it: its Gradle version, its resolved dependencies and the JVM it builds on.
- When a call can't do what was asked, the agent is told so and what to try instead, rather than getting a partial answer passed off as whole or waiting with no end.
- An agent can cancel a call it no longer needs and run calls side by side.
- Agents sharing one server, or one machine, never stop or change each other's builds and sessions.

## Non-functional requirements

- **Where it runs.** On the developer's own machine, Windows, macOS or Linux, beside the agent and the project, on JDK 21 or newer. The client launches it, or several clients connect to one running server. It is never reachable from beyond that machine, and has no authentication.
- **Every client alike.** It behaves the same in the agents it's built for, Claude Code, Codex, opencode, pi and Antigravity, and what an agent can do with it relies on nothing only some of them support. Where some of them have an easier way to the same result, such as loading the skills from the server, it offers that to them and keeps the way the others need. Other clients get no work of their own.
- **Results arrive whole.** The results agents get in their ordinary work, pages, lists and summaries, fit inside what those clients show the agent without cutting them or moving them to a file. A rare long text, such as an error carrying a whole stack trace, is left to the client, which in all of them but Codex keeps the whole text in a file.
- **Quick after the first call.** A call that needs Gradle to run, or the first on a project, may wait while Gradle resolves, downloads or indexes; reads, searches and queries over what's already there come back at once.
- **No hangs.** Anything waiting on a lock, the network or another process gives up with an error, and long work reports progress while it runs.
- **Light on the machine.** Downloads and indexes are shared across projects and server processes rather than repeated. Builds and REPL sessions the server starts for an agent end with the server at the latest, and a REPL session sooner once it sits idle; Gradle's daemons follow Gradle's own rules.

## Things and words

- **Project root**: the directory holding the Gradle build. Every call takes one, or falls back to `GRADLE_MCP_PROJECT_ROOT`.
- **Project path**: a Gradle project inside the build, like `:app`. **Configuration** and **source set** narrow it further; `:buildscript` is the virtual source set for a project's plugins.
- **Build ID**: what a build run through the server is known by. Agents use it to wait for, query or stop that build.
- **Coordinates**: `group:name:version[:variant]`, the string dependency filters match against with a regex.
- **Scope**: the project, configuration, source set or Gradle's own source that a source read or search runs over.
- **Declaration, full-text and glob search**: searching sources by symbol name, by text, or by file path.
- **Wrapper version** and **latest stable**: the Gradle version a project builds with, and the newest Gradle release. Docs default to the first and fall back to the second.
- **Skill**: a shipped guide that teaches an agent a Gradle workflow.
- **REPL session**: a running Kotlin process with a project source set's classpath. It's known by the **session ID** `start` returns, which agents pass to run snippets in it, restart it or stop it.

## Features

- [Server](server/README.md): installing, connecting and configuring the server, and the conventions every tool shares.
- [Builds](builds/README.md): running Gradle commands, watching progress, and reading tasks, tests, failures and console output afterwards.
- [Dependencies](dependencies/README.md): the resolved dependency graph, why a version was chosen, who depends on what, and what can be upgraded.
- [Dependency sources](dependency-sources/README.md): reading and searching the source of dependencies, plugins, the JDK and Gradle.
- [Gradle docs](gradle-docs/README.md): searching and reading the official Gradle documentation for the project's Gradle version.
- [Project runtime](project-runtime/README.md): running Kotlin against the project's classes, including rendering Compose UI.
- [Skills](skills/README.md): the agent skills the server ships and installs.

## Where it's heading

Changes decided and waiting to be built are in the [roadmap](roadmap.md), in the order to build them. Each feature's README says where that feature is heading beyond that.

Reading, indexing and searching sources is moving to sources-mcp, a separate server being built to take over the [dependency sources](dependency-sources/README.md) feature.

## Decisions

- **No backward compatibility for tools** (2026-05-01). Tool names, parameters and output change freely, with no aliases or deprecation period. Gains: tools stay shaped for how agents use them now, with no compatibility shims. Costs: a client or prompt that hard-codes an old name breaks. Rejected: deprecating before removal, because agents read the current descriptions on every session and keep no memory of old ones.
- **Stateless offset and limit paging** (2026-03-05, reads 2026-11-30, page size 2026-12-09, size note 2026-12-11). Every tool with large output takes `offset` and `limit`, re-runs the query for the requested window, and ends with the range, the total and the next offset. A file or page read, an expanded build item included, is paged by lines: it comes back whole unless a range is asked for. Every page, of lines or of a list, stops so that the whole result stays under 10 KB counted in bytes, the smallest limit among the clients the product targets: Antigravity moves a larger result to a file, and pi cuts one past 20 KB ([research](research/mcp-clients.md)). A page the size ended before `limit` did says so. Gains: one paging shape across tools that every targeted client shows whole, and no server-side cursor state. Costs: deep pages re-run the query; a file or docs page over about 10 KB takes several calls in every client, Claude Code and Codex included, which would show three times as much in one. Rejected: Lucene `searchAfter` cursors, which need state from the previous call; for reads, the 100-line listing default, which splits ordinary files, and no size limit, which lets a large file pass the client's limit; a page size per client, told apart by the name a client gives as it connects, which makes the same call return different pages in different clients; 30,000 characters, the size until 2026-12-09, which pi cuts and Antigravity moves to a file.
- **Results are text** (2026-11-30). Tools return text content, with no `outputSchema` or `structuredContent`. Gains: every client shows the agent the same result. Costs: an agent scripting calls in code mode parses text instead of reading fields. Rejected: structured output beside the text, because clients disagree on it: Claude Code replaces the text with the JSON, Gemini CLI and Cursor ignore the structured part, and MCP's roadmap plans to redesign the pair ([research](research/mcp-clients.md)).
- **Tool descriptions steer, briefly** (2026-05-01, wording 2026-11-30). Each description says what the tool is for, when to use it instead of the obvious alternative (shell, grep, web search), and which tool to use next, in a few sentences. From 2026-11-30, what a parameter does and its syntax are said once, in that parameter's description, and all of the text is plain statements: no capitalised rules, no internals the agent can't act on, no history of earlier versions, and no worked calls, keeping an example only where it shows syntax an agent couldn't guess, such as `fqn:` or a source path. The server instructions give the reasons to use the tools over the shell rather than ordering it. Gains: agents pick the right tool without trial calls, and current models, which over-apply capitalised rules and copy examples, use each tool as far as it goes. Costs: descriptions must be re-checked whenever a neighbouring tool changes. Rejected: long, exhaustive descriptions (2026-03-25), which agents skim and clients truncate; capitalised rules and worked examples, which current models follow too literally ([research](research/mcp-clients.md)).
