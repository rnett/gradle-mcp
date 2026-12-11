# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Timeouts progress can't reset** ([Builds](builds/README.md)): Codex ends any call at 300 seconds whatever progress it gets, and Claude Code's desktop app cuts one at about a minute where whether progress helps is unknown, so a foreground build or `wait_build` that runs longer is ended there however much it reports ([research](research/mcp-clients.md)).
