# Project runtime

Running Kotlin against the project's own classes and dependencies, for when an agent needs to see what code actually does rather than read it: check a utility's output, probe state, try an API, or render a Compose UI and look at it. The tool is `kotlin_repl`, with the `interacting-with-project-runtime` and `verifying-compose-ui` [skills](../skills/README.md) as its guides.

## What it does

`kotlin_repl` starts a session on one project and source set: Gradle builds that source set's classpath, optionally with extra dependencies, environment and opt-ins, and a separate JVM starts a Kotlin REPL on it. Snippets the agent runs keep their state between calls. A snippet that doesn't compile leaves no trace in later snippets, and neither does one that throws while it runs, apart from what it did before it threw, such as output or changes to earlier snippets' values. None of its declarations or imports stay: a name it redeclared keeps its earlier value, and a new name is an unresolved-reference error, never a leftover default like `0`. A snippet can return rich output through the injected `responder`: images (a rendered Compose `ImageBitmap` comes back as a PNG the agent can see), Markdown and HTML.

Several sessions can run at once, so agents sharing one server each keep their own. `start` without an ID begins a new session and returns its ID, and `run` and `stop` take that ID. Only the server mints IDs: leaving the ID out of `run` or `stop` is an error that says to pass the one `start` returned, and an ID the server doesn't know, passed to any command, is an error that says to start a new session without one. `start` with an ID the server knows replaces that session under the same ID, which is how an agent picks up changed sources in one call, and leaves every other session alone. An idle session's JVM exits on its own after 15 minutes. The session keeps its ID: a `run` on it says it ended after 15 idle minutes, and `start` with the ID brings it back with fresh state.

Compose UI renders on the JVM through the same session, for desktop and multiplatform code that doesn't need Android or other platform APIs.

## Not this

- Not for learning an API's shape. Reading its source with [dependency sources](../dependency-sources/README.md) is cheaper.
- Not a way to change project files. The skill tells agents never to without the developer's approval.
- No Android or other platform-specific rendering.
- No dedicated tool for rendering a Compose preview from a file and function name. Agents write the render snippet themselves, as the `verifying-compose-ui` skill shows.
- No listing of running sessions. An agent keeps the ID `start` gave it, and a list would show it other agents' sessions, which are the ones it must not use.

## Where it's heading

Nothing recorded beyond the product's direction.

## Notes
