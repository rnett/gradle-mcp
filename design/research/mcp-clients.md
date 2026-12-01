# MCP and its clients, late 2026

What the protocol and the main clients do now that bears on how this server shapes its tools, results and skills. Gathered 2026-11-30 from the sources named on each line; client behaviour moves fast, so check a line before building on it months later.

## The protocol

- Two revisions since 2025-06-18. **2025-11-25** added experimental tasks, URL-mode elicitation, sampling with tools, icons, and input validation errors as `isError` results ([changelog](https://modelcontextprotocol.io/specification/2025-11-25/changelog)). **2026-07-28** made MCP stateless: `server/discover` replaces `initialize` and carries the server instructions, server-initiated requests (elicitation, sampling, roots) become multi-round-trip results, tasks move to the `io.modelcontextprotocol/tasks` extension, and roots, sampling, logging and HTTP+SSE are deprecated ([changelog](https://modelcontextprotocol.io/specification/2026-07-28/changelog.md)).
- For state across calls the 2026-07-28 spec says servers "use explicit, server-minted handles passed as ordinary tool arguments", which is what Build IDs are.
- **Skills over MCP** is an official extension (`io.modelcontextprotocol/skills`, SEP-2640, beta): `skill://` resources with `skills/list` and `skills/get` ([extension](https://modelcontextprotocol.io/extensions/skills/overview.md)).
- `content` versus `structuredContent`: the [roadmap of 2026-11-16](https://modelcontextprotocol.io/development/roadmap.md) says returning both "has confused server and client authors alike and produced diverging implementations", and plans to redesign `tools/call` for the 2027-03-30 revision.
- The Kotlin SDK's latest release is **0.16.0** (2026-10-27), speaking up to 2025-11-25. The 2026-07-28 runtime (PR #985) and the skills extension (issue #1020) are open, both under the 0.17.0 milestone ([releases](https://github.com/modelcontextprotocol/kotlin-sdk/releases), [milestones](https://github.com/modelcontextprotocol/kotlin-sdk/milestones)). Clients that speak both eras fall back to `initialize` with an older server ([versioning](https://modelcontextprotocol.io/specification/2026-07-28/basic/versioning.md)).

## What the clients do with a server

| | Claude Code | opencode | Codex CLI | Gemini CLI |
|---|---|---|---|---|
| Tool definitions at session start | Names only; descriptions load through tool search (on by default) | Code mode by default; tools behind `search` | Deferred in the Agents API | Loaded |
| Server instructions | Loaded, capped at 4,096 chars | Injected as `<mcp_instructions>` | Not confirmed | Appended to the system prompt |
| `structuredContent` beside text | Replaces the text with the JSON (observed) | V1 dropped it; V2 unconfirmed | Kept | Ignored on the model's path |
| `readOnlyHint` | Runs such calls in parallel | Ignored | Skips approval in `auto` and `writes` modes; runs in parallel | Plan-mode policy input only |
| Tasks extension | Supported | No | Not confirmed | No |

Sources: [Claude Code MCP](https://code.claude.com/docs/en/mcp), [opencode MCP](https://opencode.ai/docs/mcp-servers/) and its `packages/core/src/mcp/client.ts` on `dev`, Codex's `codex-rs/core/src/mcp_tool_call.rs` and `tools/handlers/mcp.rs` on `main`, [Gemini CLI MCP](https://geminicli.com/docs/tools/mcp-server/) and issue #29526; the Claude Code `structuredContent` behaviour is a practitioner's inspection ([StartAITools, 2026-11-05](https://startaitools.com/posts/mcp-structuredcontent-claude-code-drops-text-content/)), not documented.

Limits that bear on long builds and large results:

- **Claude Code:** about 28 hours wall clock per call; a stdio call with no response or progress for 30 minutes is aborted, and progress resets that clock. Calls still running after two minutes move to a background task. The transcript warns when a result passes 10,000 tokens. A text result over 25,000 tokens (`MAX_MCP_OUTPUT_TOKENS`) or over 50,000 characters, whichever comes first, is saved to a file and the model gets the path instead; a tool can raise its own character threshold to at most 500,000 with `_meta["anthropic/maxResultSizeChars"]`. How it counts tokens isn't documented ([MCP output limits](https://code.claude.com/docs/en/mcp), read 2026-11-30).
- **opencode:** a 12-hour hard limit per call (`timeout.execution`), not reset by progress; 30 seconds each for startup and tool listing. Its default `protocol: "auto"` probes stdio servers with `server/discover`, capped at five seconds (`packages/core/src/mcp/client.ts:1064-1070` on `dev`); Kotlin SDK 0.16.0 answers that probe with method-not-found at once (its `Protocol.kt:574-599`), so opencode falls straight back to `initialize` with this server. A result over 2,000 lines or 50 KiB keeps its head, and the full text goes to a file the model is pointed at (`tool_output.max_lines`/`max_bytes`; `packages/core/src/tool-output.ts` on `dev`, 2026-11-30).
- **Codex CLI:** about 10,000 tokens per result by default with a 20% allowance, estimated at 4 bytes per token, so about 48 KB. Over it, the middle is cut and head and tail kept, with nothing saved; `mcp_servers.<id>.tools.<tool>.output_token_limit` raises it per tool from 0.152.0 (`codex-rs/utils/output-truncation`, `codex-rs/core/src/tools/handlers/mcp.rs` on `main`, 2026-11-30).
- **Gemini CLI:** 40,000 characters by default (`tools.truncateToolOutputThreshold`). Over it, the first fifth and last four-fifths of that are kept and the full text saved to a file ([configuration](https://geminicli.com/docs/reference/configuration/), `packages/core/src/scheduler/tool-executor.ts` on `main`, 2026-11-30).
- **Characters per token:** Claude's tokenizer since Opus 4.7 gives about 2.7 to 2.9 characters per token for code and 3.0 to 3.6 for Markdown and English prose, by a third party's `count_tokens` measurement on small samples ([claudecodecamp, 2026-04-16](https://claudecodecamp.com/p/i-measured-claude-4-7-s-new-tokenizer-here-s-what-it-costs-you)). No Java or Kotlin figure was found.

## Writing for current models

- Anthropic: "If your prompts were designed to reduce undertriggering on tools or skills, these models might now overtrigger. The fix is to soften any aggressive language" ([prompting best practices](https://platform.claude.com/docs/en/build-with-claude/prompt-engineering/claude-prompting-best-practices)).
- agentskills.io: of each passage, ask "Would the agent get this wrong without this instruction? If the answer is no, cut it" ([best practices](https://agentskills.io/skill-creation/best-practices.md)). The spec caps a description at 1,024 characters and recommends a body under 500 lines ([specification](https://agentskills.io/specification)).
- Worked examples in a tool description narrow how the model uses the tool; put each rule once in the schema and description instead. This comes from the agent-config reports on harness prompts and the `meta_authoring` skill built from them, not from a vendor document.
- MCP against the CLI: [Scalekit (2026-03-11)](https://www.scalekit.com/blog/mcp-vs-cli-use) measured 4 to 32 times more tokens through GitHub's remote MCP server, 43 tools loaded up front, than through the `gh` CLI. [CircleCI (2026-11-03)](https://circleci.com/blog/mcp-vs-cli/) argues the CLI wins the local inner loop and MCP wins where structured results replace log scraping. Neither measured a local server with deferred tool loading.
