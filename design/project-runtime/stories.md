# Project runtime stories

## The probe a utility story

The agent isn't sure how the project's `SlugGenerator` treats accented characters, and the tests don't cover it. It starts a session on `:core`'s main source set, runs `SlugGenerator.slugify("Crème brûlée")`, sees the result, and tries three more inputs in the same session. It writes the missing test from what it saw and stops the session.

## The render a component story

The developer asks the agent to check that a settings screen's dark theme looks right. Following the Compose skill, the agent starts a session on `:desktopApp`'s main source set, renders the `SettingsScreen` composable in both themes to images with `responder.render`, and looks at them. It spots a low-contrast label, fixes the colour, restarts the session to pick up the change, and renders again.

## The forgotten session story

An agent starts a session to try something and then moves on to other work without stopping it. Fifteen minutes later the REPL's JVM exits on its own, so nothing is left holding memory on the developer's machine. When the agent comes back, it starts a new session.
