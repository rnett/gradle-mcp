# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Unused `BuildManager.require`** ([Builds](builds/README.md)): nothing calls it, yet it still throws the old unknown-build text ("Unknown or expired build ID"), which no longer matches the tools' message ("No build has the ID …", `McpGradleHelpers.kt:29`); `BuildManager.kt:103-109`.

