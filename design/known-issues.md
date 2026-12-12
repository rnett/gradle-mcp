# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **jbang on Windows in Claude Code** ([Server](server/README.md)): the docs' `"command": "jbang"` may not start in Claude Code on Windows, where `jbang` is a `.cmd` and reports of a bare `npx` failing with `spawn ENOENT` reach 2.1.156; not tried ([research](research/mcp-clients.md), [#58510](https://github.com/anthropics/claude-code/issues/58510)).
