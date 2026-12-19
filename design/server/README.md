# Server

How the developer installs and connects the server, what they can configure, and the behaviour every tool shares. The developer sets this up once; after that, agents see only the tools and the server's instructions.

## Who uses it

The **developer** sets it up: one entry in their MCP client's config, a default project, perhaps one server shared by several clients. Which of those it is depends on the agent's harness, so a server launched by its client and one shared server are both everyday use. After that they come back to it only when something changes or goes wrong: a new client or machine, a build that needs something from their environment, a call that failed and sent them to the log, a disk filling up. **Agents** never call it as such, but meet it in every session: the server's instructions when they connect, and the conventions every tool follows for the project root, progress, paging, cancellation and errors. The **maintainer** releases it, and a release reaches developers the next time their client starts the server.

## Principles

- **Every start runs the newest release, by default.** The documented install line asks jbang for the latest release each time the server starts, so developers have no upgrade step and agents always get the tools and skills as they are now, which the product's decision against backward compatibility relies on. The price is that each start checks Maven Central first, and a bad release reaches everyone at their next restart; a developer who can't take that names a release instead.
- **Configured once, chosen per call.** The server takes only what has to be settled before the first call: the default project root, where it keeps its files, and how clients reach it. Everything else, such as the project, the JVM or a build's environment, the agent chooses on the call, so the same call means the same thing in every client and on every machine. In exchange, an agent repeats those choices on each call.

## User requirements

- The developer can add the server to their MCP client with one config entry, without cloning or building anything, and the agent's next session uses it.
- The developer can run one server that several clients and agents use at once, each on its own project.
- A developer who needs to stay on one release can name it in the install line.
- The developer can find the server's log when a call goes wrong, and choose where the log and the caches live.
- An agent learns as it connects to use these tools for Gradle work rather than the shell, and which Gradle release is current, and is told when the server couldn't check and is using its own version instead. An agent whose client doesn't show it the server's instructions learns the release from its first result instead.
- An agent that leaves out the project root works on the developer's default project, and is told plainly when there is none.
- An agent holding a Build ID or session from before the server restarted is told it no longer exists, and is never handed another build or session in its place.
- The maintainer can ship a release that reaches developers at their next client restart, with no edit to the catalog or the install line.

## Non-functional requirements

These are beyond the product's own.

- **Windows, macOS and Linux alike.** It installs and behaves the same on each, including how it links, locks and deletes files.
- **Starts without the network.** Starting waits only seconds on the network, and with none it starts from the release already downloaded, with its own Gradle version standing in for the latest ([research](../research/jbang.md)).
- **Bounded on disk.** What it keeps, caches and logs alike, stays in check without the developer clearing it by hand: what no call has used for about a month goes.
- **No secrets in the log, ideally.** The developer should be able to attach the log to an issue, so the server doesn't write the values of their environment, their tokens or their credentials into it.

## Things and words

- **Server instructions**: what a client hands the agent when it connects, before any tool is loaded: why to use these tools over the shell, and the latest stable Gradle release.
- **Client-launched** and **shared server**: the server a client starts for itself over stdio, which ends when the client closes, and one started with `server` that several clients reach over Streamable HTTP.
- **Working directory**: `~/.mcps/rnett-gradle-mcp`, where the server keeps its caches, locks and logs.

## What it does

The server needs JDK 21 or newer and is run with jbang, either from the `gradle-mcp@rnett` catalog alias (`gradle-mcp-snapshot@rnett` for snapshots) or by its Maven Central coordinates. The install docs show how to stay on one release, by naming its version in the coordinates, since the alias always takes the newest. With no arguments it speaks MCP over stdio, which is what MCP clients launch by default. With `server` or `streamable-http` it serves Streamable HTTP on port 47813 instead, for clients that connect to a running server.

The developer can set a default project root with `GRADLE_MCP_PROJECT_ROOT`, so calls that omit `projectRoot` use it; a call that has neither fails with an error saying so. The server keeps its caches, locks and logs under `~/.mcps/rnett-gradle-mcp`, which `GRADLE_MCP_WORKING_DIR` and `GRADLE_MCP_LOG_DIR` can move, and the jars and init scripts it unpacks for itself live there too, as do the source tools' parser libraries. Each start removes the unpacked files no call has used for about a month, and what older releases left under `~/.gradle-mcp`, their parser libraries included, keeping only a few empty lock files there. The log keeps about twenty days, and no more than about 100 MB of earlier days, trimmed at each start as well as when it rolls over. If logging itself can't start, the reason goes to standard error rather than to a file. The log records the calls, builds and REPL sessions the server handles and its errors, but not the developer's environment, the properties, JVM arguments and command lines the agent passes, or what builds and snippets print or return, so a developer can attach it to an issue after a skim.

The install docs say where the entry goes in each client the product targets. Claude Code, pi and Antigravity take the same `mcpServers` entry, each in its own file; opencode and Codex each get an entry in their own format. Since Antigravity asks the developer before every MCP call, the docs give the permission rules that let the read-only tools below run without asking, and the one rule that allows every tool.

Builds, dependency reports and REPL sessions start from the server's environment unless the agent asks for another, so the server needs the variables the developer's builds read. Codex passes a server only a short list of its own, so the docs' Codex entry forwards `JAVA_HOME` and `GRADLE_USER_HOME` and says to add any other the developer's builds read, such as an SDK path, a proxy or a credential.

When a client connects, the server's instructions tell the agent to use its tools for Gradle work rather than the shell, giving the reasons: results it can query, background builds it can wait on, and sources the shell can't reach. They also state the latest stable Gradle version, which the server looks up once at startup. Their first line says what the server is for, to use it rather than the shell, and the latest version, short enough to survive pi and Codex, which show only that line, cut to 250 characters. The first result of each session ends with the latest version too, for agents whose client didn't show the instructions, such as Antigravity's.

Across every tool:

- Progress notifications are sent while a call runs, but only when the client asked for them with a progress token, and never after the call returns. A call with nothing new to report for 15 seconds sends its latest progress again, so a client that ends silent calls, such as pi after a minute, keeps waiting.
- Large results are paged with `offset` and `limit`, and the output says which range it shows, the total, and the offset for the next page. Each page, lists included, stays under 10 KB, so every client the product targets shows it whole, and a page that size ended before `limit` did says so. A line or list item longer than a page on its own keeps its start, with a note saying it was cut and, where there is one, how to get the rest.
- A client can cancel a call, and the server stops handling it. A Gradle run the call started for itself, such as a foreground build, a dependency report or a REPL session's setup, stops with it, while a background build runs on until it's stopped. Concurrent calls on one connection don't wait for each other.
- In a client that ends long calls on its own, a call waiting on a Gradle run of its own returns that run's Build ID shortly before that point and leaves it running: a foreground build, and a dependency report or a REPL `start`. [Builds](../builds/README.md) says which clients end calls and when.
- The tools that change nothing outside the server's own caches are marked read-only, so clients that honour the mark run them in parallel or without asking for approval: `wait_build`, `gradle_docs`, `lookup_maven_versions`, `inspect_dependencies`, `read_dependency_sources` and `search_dependency_sources`.

## Not this

- Not for exposure beyond the local machine. There is no authentication, and the docs say never to expose it to the internet.
- No SSE mode from the command line. The transport exists in code but only tests use it.
- No project root from MCP client roots. The root comes from the call or the environment variable.

## Where it's heading

Nothing recorded beyond the product's direction.

## Notes

- Every call on one project root connects through one shared Tooling API `GradleConnector` (`GradleConnectionService.kt:15-27`), whose javadoc says a connector isn't thread-safe and concurrent use needs one per thread. Concurrent calls on one root already happen, such as any call while a background build runs; the only unguarded write found is the connector's lazily set distribution, and `ConcurrentSameProjectTest` runs two builds on one root. Found 2026-11-30.
