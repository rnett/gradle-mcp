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

## Where it's heading

- Step 6: a dedicated tool that renders a Compose preview given a file and a function name or line, without writing REPL code.
- Step 10: a REPL that doesn't depend on one Kotlin version.

## Notes

- The `verifying-compose-ui` skill documents helpers (`renderComposable`, `displayImage`, `renderPreview`) that the REPL doesn't provide, and names a `project_repl` tool that doesn't exist. What exists is `kotlin_repl` and `responder.render(...)`.
- The two skills each carry an identical copy of the session-setup reference. The build step that was meant to keep them in sync was removed.
