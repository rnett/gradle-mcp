# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Long dependency reports and REPL starts cut** ([Dependencies](dependencies/README.md), [Project runtime](project-runtime/README.md)): `inspect_dependencies` and a REPL `start` wait on their own Gradle run with no bound (`GradleDependencyService.kt:456-465`, `ReplEnvironmentService.kt:47-63`), so one that takes over three minutes in Antigravity or five in Codex, as a first resolution with many downloads might, is cut and its run stopped. On the shared server Claude Code cuts them after a minute, because the server answers a call only when it finishes and Claude Code gives an HTTP server a minute to start answering. Whether either happens in practice wasn't measured ([research](research/mcp-clients.md)).
