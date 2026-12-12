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
- The targeted agents' skill directories, read 2026-12-11. `~` is the home directory on every system, `%USERPROFILE%` on Windows.

  | Agent | User level | Project level |
  |---|---|---|
  | Claude Code | `~/.claude/skills/` | `.claude/skills/` from the start directory up to the repository root |
  | Codex CLI | `~/.agents/skills/`; `$CODEX_HOME/skills/` (default `~/.codex`), which the source calls deprecated | `.agents/skills/` from the working directory up to the project root |
  | opencode | `~/.config/opencode/skills/` (also on Windows), `~/.claude/skills/`, `~/.agents/skills/` | `.opencode/skills/`, `.claude/skills/`, `.agents/skills/` from the working directory up to the filesystem root |
  | pi | `~/.pi/agent/skills/`, `~/.agents/skills/` | `.pi/skills/` in the working directory; `.agents/skills/` up to the repository root |
  | Antigravity | `~/.gemini/config/skills/`; its CLI also `~/.gemini/antigravity-cli/skills/` and `~/.gemini/skills/` | `.agents/skills/` up to the repository root |

  Variables that move them: `CLAUDE_CONFIG_DIR` moves `~/.claude`, though its docs don't name skills among what moves; `XDG_CONFIG_HOME` and `OPENCODE_CONFIG_DIR` move opencode's own directory; `PI_CODING_AGENT_DIR` moves `~/.pi/agent`; `~/.agents` is fixed at the home directory in every agent. Antigravity documents none. Sources: Claude Code [skills](https://code.claude.com/docs/en/skills), [`.claude` directory](https://code.claude.com/docs/en/claude-directory) and [env vars](https://code.claude.com/docs/en/env-vars); [Codex skills](https://developers.openai.com/codex/skills) and `codex-rs/ext/skills/src/host_roots.rs` on `main` at `cc02805`; [opencode skills](https://opencode.ai/docs/skills/) and `packages/core/src/config/discovery.ts` on `dev` at `0f52f58`; pi `packages/coding-agent/docs/skills.md` and `src/core/package-manager.ts` on `main` at `8d3d0b4`; Antigravity [skills](https://antigravity.google/docs/skills.md) and [customization discovery](https://antigravity.google/docs/customization-discovery.md).
- Antigravity cuts a preloaded skill body past 24,000 bytes, keeping the top, and reads files on demand 800 lines or 46,080 bytes at a time. The largest shipped file, `using-gradle`'s `SKILL.md`, was 10,287 bytes on 2026-12-05.
- Gemini CLI stopped serving free and Google AI Pro and Ultra accounts on 2026-06-18, moving them to Antigravity's CLI; this rests on secondary write-ups ([dev.to, 2026-10-22](https://dev.to/skryvo/gemini-cli-mcp-and-extensions-after-the-antigravity-move-2aa7)), since Google's announcement wasn't reachable. The project no longer targets it.
- Installers outside an agent, read 2026-12-11. Context7's CLI removed its `skills` commands in 0.8.0 ("Remove the deprecated `skills` and `generate` commands from `ctx7`", [changelog](https://raw.githubusercontent.com/upstash/context7/master/packages/cli/CHANGELOG.md)), so `npx ctx7 skills install` no longer exists; Context7's [skills over MCP](https://context7.com/docs/howto/skills-over-mcp) is a dashboard feature served by its own MCP server, not an install. Vercel's `skills` CLI (`npx skills add owner/repo`, Node 22.20 or later) installs every file in a skill folder, and finds skills outside its standard locations through a recursive search or a `skills.sh.json` at the repository root listing the container directories ([README](https://raw.githubusercontent.com/vercel-labs/skills/main/README.md), [commands](https://raw.githubusercontent.com/vercel-labs/skills/main/docs/commands.md)); not checked whether it finds `src/main/skills/` without that file.
- Fields beyond `name` and `description` differ by agent: Claude Code reads `when_to_use` and a dozen others, Codex reads `metadata.short-description`, Gemini CLI reads only `name` and `description`. Claude Code, opencode and Grok Build ignore unknown keys; the reference validator and Roo Code are strict about `name` matching the directory.
