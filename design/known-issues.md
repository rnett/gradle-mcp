# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Codex trims the server's environment** ([Server](server/README.md)): Codex starts a stdio server with only a whitelist of its own variables, so a build that inherits the server's environment there gets no `JAVA_HOME` or other variables of the developer's unless the config names them, which no other targeted client does ([research](research/mcp-clients.md), Codex's `create_env_for_mcp_server`).
- **jbang on Windows in Claude Code** ([Server](server/README.md)): the docs' `"command": "jbang"` may not start in Claude Code on Windows, where `jbang` is a `.cmd` and reports of a bare `npx` failing with `spawn ENOENT` reach 2.1.156; not tried ([research](research/mcp-clients.md), [#58510](https://github.com/anthropics/claude-code/issues/58510)).
