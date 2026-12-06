# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **UUID session and failure IDs** ([Project runtime](project-runtime/README.md), [Builds](builds/README.md)): REPL session IDs and build failure IDs are full UUIDs, which an agent copies into later calls at about 23 tokens each and less reliably than a short ID ([research](research/agent-handles.md)); `ReplTools.kt:123`, `FailureIndexer.kt:21`, shown in summaries at `GradleOutputs.kt:92`.
- **Unused `BuildManager.require`** ([Builds](builds/README.md)): nothing calls it, yet it still throws the old unknown-build text ("Unknown or expired build ID"), which no longer matches the tools' message ("No build has the ID …", `McpGradleHelpers.kt:29`); `BuildManager.kt:103-109`.

