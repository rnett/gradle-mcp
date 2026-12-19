# Roadmap

Changes the maintainer has decided to build and that aren't built yet, in the order to build them. Ideas not yet decided stay under each feature's "where it's heading". The first item was on the repository's earlier `roadmap.md`.

## Report ignored tests the way the IDE does

[Builds](builds/README.md). From the earlier roadmap: "Investigate how tests with `@Ignore` are reported, compare with IDE." Today the tests view gives pass, fail and skip counts, and shows tests interrupted by a cancel as cancelled rather than skipped. Open: whether a test marked `@Ignore` (or JUnit 5's `@Disabled`) comes through as skipped, with or without the reason given in the annotation, and how that compares with the IDE's ignored state. It starts as an investigation; a change to what the tests view shows would need approval 1.

## Reach agents in pi and Antigravity with the server instructions

[Server](server/README.md). An agent should learn as it connects to use these tools for Gradle work and which Gradle release is current ([server requirements](server/README.md)); found 2026-12-05. Known: pi shows the model only the first line of the instructions, and only when the developer's config gives the server no `description`. That first line says why to use the tools, while the latest Gradle version is on a line of its own after it (`DI.kt:251-258`), so pi's agents never see the version. Antigravity saves the instructions to a file and isn't said to show them to the model ([research](research/mcp-clients.md)). Open: whether the version moves into the first line, and what can reach Antigravity's agents at all, where the tool descriptions and the skills are the other routes and the server decision on the latest Gradle version keeps it out of tool descriptions. It waits on nothing. Likely only the build, unless the version goes into a tool description, which reverses that decision.

## Set up pi and Antigravity in the docs

[Server](server/README.md). A developer using pi or Antigravity should find a config that works well there ([product requirements](README.md)); found 2026-12-05. Known: the README and docs show one generic `mcpServers` entry and name no client (`README.md:48,70`, `docs/index.md:77`). pi reads `~/.pi/agent/mcp.json` or `.pi/mcp.json`. Antigravity reads `~/.gemini/config/mcp_config.json` or `.agents/mcp_config.json`, asks the developer to approve every MCP call that no rule such as `mcp(gradle/*)` allows, and gives each call three minutes unless `timeoutSeconds` says otherwise ([research](research/mcp-clients.md)). Both read skills from `.agents/skills/` ([research](research/agent-skills-clients.md)). Open: which tools to suggest allowing without approval in Antigravity. It waits on nothing. Likely only the build.
