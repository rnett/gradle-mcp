# Server

How the developer installs and connects the server, what they can configure, and the behaviour every tool shares. The developer sets this up once; after that, agents see only the tools and the server's instructions.

## What it does

The server needs JDK 21 or newer and is run with jbang, either from the `gradle-mcp@rnett` catalog alias (`gradle-mcp-snapshot@rnett` for snapshots) or by its Maven Central coordinates. With no arguments it speaks MCP over stdio, which is what MCP clients launch by default. With `server` or `streamable-http` it serves Streamable HTTP on port 47813 instead, for clients that connect to a running server.

The developer can set a default project root with `GRADLE_MCP_PROJECT_ROOT`, so calls that omit `projectRoot` use it; a call that has neither fails with an error saying so. The server keeps its caches, locks and logs under `~/.mcps/rnett-gradle-mcp`, which `GRADLE_MCP_WORKING_DIR` and `GRADLE_MCP_LOG_DIR` can move.

When a client connects, the server's instructions tell the agent to use its tools for Gradle work rather than the shell, giving the reasons: results it can query, background builds it can wait on, and sources the shell can't reach. They also state the latest stable Gradle version, which the server looks up once at startup.

Across every tool:

- Progress notifications are sent while a call runs, but only when the client asked for them with a progress token, and never after the call returns.
- Large results are paged with `offset` and `limit`, and the output says which range it shows, the total, and the offset for the next page.
- A client can cancel a call, and the server stops handling it. Concurrent calls on one connection don't wait for each other.
- The tools that change nothing outside the server's own caches are marked read-only, so clients that honour the mark run them in parallel or without asking for approval: `wait_build`, `gradle_docs`, `lookup_maven_versions`, `inspect_dependencies`, `read_dependency_sources` and `search_dependency_sources`.

## Not this

- Not for exposure beyond the local machine. There is no authentication, and the docs say never to expose it to the internet.
- No SSE mode from the command line. The transport exists in code but only tests use it.
- No project root from MCP client roots. The root comes from the call or the environment variable.

## Where it's heading

Nothing recorded beyond the product's direction.

## Notes

- Some files still live under the old `~/.gradle-mcp` directory instead of the working directory: init scripts, bundled jars, the tree-sitter parser cache, and the log directory's fallback when nothing sets one.
- Every call on one project root connects through one shared Tooling API `GradleConnector` (`GradleConnectionService.kt:15-27`), whose javadoc says a connector isn't thread-safe and concurrent use needs one per thread. Concurrent calls on one root already happen, such as any call while a background build runs; the only unguarded write found is the connector's lazily set distribution, and `ConcurrentSameProjectTest` runs two builds on one root. Found 2026-11-30.
