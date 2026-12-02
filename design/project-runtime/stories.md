# Project runtime stories

## The probe a utility story

The agent isn't sure how the project's `SlugGenerator` treats accented characters, and the tests don't cover it. It starts a session on `:core`'s main source set, runs `SlugGenerator.slugify("Crème brûlée")`, sees the result, and tries three more inputs in the same session. It writes the missing test from what it saw and stops the session.

## The render a component story

The developer asks the agent to check that a settings screen's dark theme looks right. Following the Compose skill, the agent starts a session on `:desktopApp`'s main source set, renders the `SettingsScreen` composable in both themes to images with `responder.render`, and looks at them. It spots a low-contrast label, fixes the colour, calls `start` again with its session's ID to pick up the change, and renders again.

## The forgotten session story

An agent starts a session to try something and then moves on to other work without stopping it. Fifteen minutes later the REPL's JVM exits on its own, so nothing is left holding memory on the developer's machine. When the agent comes back and runs a snippet, it's told the session ended after 15 idle minutes, so it calls `start` with the same ID and sets up the state it needs again.

## The agents sharing a server story

The developer has two agents working on the same desktop app at once, both through one server. One is checking the settings screen in dark theme and the other the onboarding flow, so each starts a session on `:desktopApp`'s test source set and gets its own ID. They render back and forth for twenty minutes, each passing its own ID to every `run`. When the first agent fixes a colour and calls `start` with its ID to pick up the change, the second agent's session, with the state it built up, carries on untouched. Neither agent knows the other is there. When each finishes, it stops its own session.
