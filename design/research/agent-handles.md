# Handles agents copy between calls

How agent harnesses and MCP servers shape the IDs they mint for an agent to pass back in a later call, and what's known about how reliably and cheaply models copy them. Gathered 2026-12-06 for the Build ID format.

## What others mint

- **Claude Code** gives a background command an ID of `b` and eight lowercase letters and digits, such as `bt2kelt7i` ([issue #31518](https://github.com/anthropics/claude-code/issues/31518), 2026-03-06). Earlier releases used six hex characters such as `46410c` ([issue #12302](https://github.com/anthropics/claude-code/issues/12302), 2025-11). Background agents get `a` and sixteen hex characters ([issue #73916](https://github.com/anthropics/claude-code/issues/73916), 2026-07-06). The CLI's source isn't public, so how they're generated wasn't checked.
- **Codex CLI** gives a running command a random integer from 1,000 to 99,999 (`rand::rng().random_range(1_000..100_000)`, [`process_manager.rs`](https://github.com/openai/codex/blob/main/codex-rs/core/src/unified_exec/process_manager.rs), `main` on 2026-12-06).
- **pi** gives tree entries the first eight hex characters of a random UUID, checked against collisions, and sessions a full UUIDv7 ([`session-manager.ts`](https://github.com/earendil-works/pi/blob/main/packages/coding-agent/src/core/session-manager.ts), `main` on 2026-12-06).
- **opencode** uses a prefix and about 26 characters, such as `ses_e8785b80dffeEX3nMsDZL6I0Zt` ([`identifier.ts`](https://github.com/anomalyco/opencode/blob/dev/packages/schema/src/identifier.ts), `dev` on 2026-12-06). When a tool parameter carried the pattern `^ses`, constrained decoding on several models emitted just `ses` instead of copying the whole ID ([issue #59293](https://github.com/anomalyco/opencode/issues/59293), 2026-10 to 2026-11).
- **Playwright MCP** numbers element refs `e1`, `e2` and on within a snapshot ([`injectedScript.ts`](https://github.com/microsoft/playwright/blob/main/packages/injected/src/injectedScript.ts), `main` on 2026-12-05).
- **MCP's tasks extension** leaves a task ID's format to the server, requiring only that it's unique and, where it acts as a bearer token, unguessable ([tasks extension draft](https://tasks.extensions.modelcontextprotocol.io/specification/draft/tasks), 2026-07-28 revision).

## How well models copy them

There's no published comparison of short ID alphabets (hex, base36, words) in tool calls. The closest evidence:

- In an aggregation task over 200 items with 100 distinct IDs, Claude Haiku made about 48 ID errors on average with UUIDs and about 6 with small integers, and Opus 4 was 80% accurate with UUIDs against 100% with integers. With 50 distinct IDs all forms did about equally well ([BoundaryML](https://boundaryml.com/blog/uuid-swap), 2025-10-03). An agent holding a handful of Build IDs is a lighter load than that task.
- In long contexts, UUIDs are the needle form models most often return incomplete or confuse with distractors ([RULER](https://arxiv.org/html/2404.06654v3) §5, 2024-08).

## What they cost

In OpenAI's `o200k_base` tokenizer a UUID takes about 23 tokens on average, measured over 5,000 samples, and sixteen hex characters about 9 ([tokid](https://github.com/Tetra-Research/tokid/blob/main/study/id-token-usage/README.md), 2026-05-06). Eight lowercase letters and digits come to about 4 to 7 by the tokenizer's splitting rules, an estimate rather than a measurement. Anthropic publishes no offline tokenizer; its models from Opus 4.7 on count about 30% more tokens than earlier ones for the same text ([token counting](https://platform.claude.com/docs/en/build-with-claude/token-counting)).
