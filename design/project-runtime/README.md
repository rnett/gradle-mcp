# Project runtime

Running Kotlin against the project's own classes and dependencies, for when an agent needs to see what code actually does rather than read it: check a utility's output, probe state, try an API, or render a Compose UI and look at it. The tool is `kotlin_repl`, with the `interacting-with-project-runtime` and `verifying-compose-ui` [skills](../skills/README.md) as its guides.

## What it does

`kotlin_repl` starts a session on one project and source set: Gradle builds that source set's classpath, optionally with extra dependencies, environment and opt-ins, and a separate JVM starts a Kotlin REPL on it. Snippets the agent runs keep their state between calls. A snippet can return rich output through the injected `responder`: images (a rendered Compose `ImageBitmap` comes back as a PNG the agent can see), Markdown and HTML.

There is one session at a time; starting a new one ends the old one. After changing project sources, the agent stops and starts the session to pick them up. An idle session's JVM exits on its own after 15 minutes.

Compose UI renders on the JVM through the same session, for desktop and multiplatform code that doesn't need Android or other platform APIs.

## Not this

- Not for learning an API's shape. Reading its source with [dependency sources](../dependency-sources/README.md) is cheaper.
- Not a way to change project files. The skill tells agents never to without the developer's approval.
- No Android or other platform-specific rendering.
- No dedicated tool for rendering a Compose preview from a file and function name. Agents write the render snippet themselves, as the `verifying-compose-ui` skill shows.

## Where it's heading

Nothing recorded beyond the product's direction. Sessions addressed by ID are on the [roadmap](../roadmap.md).

## Notes
