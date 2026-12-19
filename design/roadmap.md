# Roadmap

Changes the maintainer has decided to build and that aren't built yet, in the order to build them. Ideas not yet decided stay under each feature's "where it's heading". The first item was on the repository's earlier `roadmap.md`.

## Report ignored tests the way the IDE does

[Builds](builds/README.md). From the earlier roadmap: "Investigate how tests with `@Ignore` are reported, compare with IDE." Today the tests view gives pass, fail and skip counts, and shows tests interrupted by a cancel as cancelled rather than skipped. Open: whether a test marked `@Ignore` (or JUnit 5's `@Disabled`) comes through as skipped, with or without the reason given in the annotation, and how that compares with the IDE's ignored state. It starts as an investigation; a change to what the tests view shows would need approval 1.

## Set up pi and Antigravity in the docs

[Server](server/README.md). A developer using pi or Antigravity should find a config that works well there ([product requirements](README.md)); found 2026-12-05. Known: the README and docs show one generic `mcpServers` entry and name no client (`README.md:48,70`, `docs/index.md:77`). pi reads `~/.pi/agent/mcp.json` or `.pi/mcp.json`. Antigravity reads `~/.gemini/config/mcp_config.json` or `.agents/mcp_config.json`, asks the developer to approve every MCP call that no rule such as `mcp(gradle/*)` allows, and gives each call three minutes unless `timeoutSeconds` says otherwise ([research](research/mcp-clients.md)). Both read skills from `.agents/skills/` ([research](research/agent-skills-clients.md)). Open: which tools to suggest allowing without approval in Antigravity. It waits on nothing. Likely only the build.
