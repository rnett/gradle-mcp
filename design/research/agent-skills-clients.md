# How agents list and load installed skills, late 2026

What the coding agents that load Agent Skills from a directory show the model before a skill is loaded, how much room they give the listing, and which front-matter fields they read. Read 2026-12-05 from the sources named on each line; client behaviour moves fast, so check a line before building on it months later.

## The format

- [agentskills.io](https://agentskills.io/specification): `name` at most 64 characters and matching its directory; `description` at most 1,024 characters; optional `license`, `compatibility` (at most 500), `metadata` (a string map) and experimental `allowed-tools`. Metadata is about 100 tokens a skill; the body is recommended under 5,000 tokens and 500 lines. The reference validator rejects any other front-matter key (`skills-ref/src/skills_ref/validator.py`).

## The listing each agent shows

| Agent | Per-description cap | Room for the whole listing | Past it |
|---|---|---|---|
| Claude Code | 1,536 characters (`skillListingMaxDescChars`) | 1% of the model's context window (`skillListingBudgetFraction`), 8,000 characters only as a fallback | Every name stays; descriptions are dropped, least-used skills first, with a warning in the `--debug` log |
| Codex CLI | 1,024 characters | `skills.max_context_tokens` (at most 10,000 tokens), else 2% of the context window, else 8,000 characters when the window is unknown | Descriptions shortened round-robin; if names alone don't fit, all descriptions go and trailing skills are left out, with a warning |
| VS Code (Copilot) | 1,024 characters | 15,000 characters of descriptions, then 5,000 characters of names only | Later skills listed by name only, then `... and N more` |
| opencode, Gemini CLI, Roo Code, Amp | none (Roo Code rejects a description over 1,024) | none | — |
| pi | none enforced; invalid fields warn rather than stop startup | none published | — |
| Antigravity | 1,024 characters | all active skills, subagents, workflows and MCP tools share a 20,000-token customization budget | The largest items are evicted first |
| Cursor, Junie, Copilot CLI | not published | not published | — |

Sources: Claude Code [skills](https://code.claude.com/docs/en/skills), [settings](https://code.claude.com/docs/en/settings-reference) and [env vars](https://code.claude.com/docs/en/env-vars); Codex `codex-rs/ext/skills/src/render.rs` on `main`; VS Code `computeAutomaticInstructions.ts` and `promptsServiceImpl.ts` on `main`; opencode `packages/core/src/skill/instructions.ts` on `dev` and [docs](https://opencode.ai/docs/skills); Gemini CLI `packages/core/src/prompts/snippets.ts` on `main`; Roo Code `src/services/skills/SkillsManager.ts` on `main`; [Amp](https://ampcode.com/docs/customize/skills); [Cursor](https://cursor.com/docs/context/skills); [Junie](https://junie.jetbrains.com/docs/agent-skills.html); pi [skills](https://pi.dev/docs/latest/skills.md) and [configuration](https://pi.dev/docs/latest/configuration.md); Antigravity [skills](https://antigravity.google/docs/skills.md) (pi and Antigravity read 2026-12-05).

The five shipped descriptions came to 1,921 characters on 2026-12-05, about a quarter of Claude Code's 8,000-character fallback.

## Directories and fields

- Every agent above loads skills from a user-level and a project-level directory. `.agents/skills/` is read by Codex, opencode, Gemini CLI, Copilot, Cursor, Junie, Roo Code and Amp, but not by Claude Code, which reads `.claude/skills/` and `~/.claude/skills/`.
- pi reads `~/.pi/agent/skills/` and `.pi/skills/`, and also `~/.agents/skills/` and `.agents/skills/` from the working directory up to the repository root. Antigravity reads `.agents/skills/` the same way and `~/.gemini/config/skills/`; its CLI also reads `~/.gemini/antigravity-cli/skills/` and `~/.gemini/skills/`, and registers each skill as a slash command.
- Antigravity cuts a preloaded skill body past 24,000 bytes, keeping the top, and reads files on demand 800 lines or 46,080 bytes at a time. The largest shipped file, `using-gradle`'s `SKILL.md`, was 10,287 bytes on 2026-12-05.
- Gemini CLI stopped serving free and Google AI Pro and Ultra accounts on 2026-06-18, moving them to Antigravity's CLI; this rests on secondary write-ups ([dev.to, 2026-10-22](https://dev.to/skryvo/gemini-cli-mcp-and-extensions-after-the-antigravity-move-2aa7)), since Google's announcement wasn't reachable. The project no longer targets it.
- Fields beyond `name` and `description` differ by agent: Claude Code reads `when_to_use` and a dozen others, Codex reads `metadata.short-description`, Gemini CLI reads only `name` and `description`. Claude Code, opencode and Grok Build ignore unknown keys; the reference validator and Roo Code are strict about `name` matching the directory.
