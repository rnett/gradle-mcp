# Project runtime stories

## The probe a utility story

The agent isn't sure how the project's `SlugGenerator` treats accented characters, and the tests don't cover it. It starts a session on `:core`'s main source set, runs `SlugGenerator.slugify("Crème brûlée")`, sees the result, and tries three more inputs in the same session. It writes the missing test from what it saw and stops the session.

## The render a component story

The developer asks the agent to check that a settings screen's dark theme looks right. Following the Compose skill, the agent starts a session on `:desktopApp`'s main source set, renders the `SettingsScreen` composable in both themes to images with `responder.render`, and looks at them. It spots a low-contrast label, fixes the colour, calls `start` again with its session's ID to pick up the change, and renders again.

## The screen review sitting

The developer has an agent build a new results screen and asks to see it before it's merged. The agent starts a session on `:desktopApp`'s test source set with Compose's UI-test libraries; Gradle builds the classpath, which takes tens of seconds. It defines a small helper that renders at a given size and density, then renders the screen's four states (empty, loading, a full table, an error) at a large-monitor size and a laptop size, a few seconds for the lot. It crops one table row at twice the scale to check alignment, dumps the semantics tree to a file to look for unlabeled buttons, tabs through the screen ten times to check the focus order, and holds the clock to catch a fade halfway.

Things go wrong along the way. A snippet throws because the error state opens a popup, so the screen has two roots; the failed snippet leaves nothing behind, and the agent reruns it fixed. Another doesn't compile for a missing import. A label turns out truncated at the laptop size, so the agent edits the source, calls `start` with its session's ID, waits for Gradle again, defines its helper again and re-renders every state, as it does after each of the three fixes the screen needs. By the time it's right, the session has taken about fifty snippets. While the agent writes up the review, the session sits idle past fifteen minutes and ends; its next snippet is told so, and one `start` brings it back. The renders go on a page in front of the developer, who points at a spacing they don't like. After one more fix and restart, the agent stops its session.

## The forgotten session story

An agent starts a session to try something and then moves on to other work without stopping it. Fifteen minutes later the REPL's JVM exits on its own, so nothing is left holding memory on the developer's machine. When the agent comes back and runs a snippet, it's told the session ended after 15 idle minutes, so it calls `start` with the same ID and sets up the state it needs again.

## The stuck snippet story

Partway through a screen review sitting, the agent drives the results screen's view model from a snippet and waits, in `runBlocking`, for its state to reach the full table. The fake repository it set up never answers, so the snippet waits for good. The developer sees the agent stuck and interrupts it, and the client cancels the call. The snippet stops at once and leaves nothing behind, so the session, with the render helper the agent defined earlier in the sitting, is still there; the agent fixes its fake and runs again. Later a snippet with a mistaken loop spins without ever waiting on anything. When its call is cancelled it can't be interrupted, so five seconds later its session ends; the agent's next `run` says a cancelled snippet didn't stop, and one `start` with the same ID brings the session back, at the cost of a Gradle build and its helper.

## The agents sharing a server story

The developer has two agents working on the same desktop app at once, both through one server. One is checking the settings screen in dark theme and the other the onboarding flow, so each starts a session on `:desktopApp`'s test source set and gets its own ID. They render back and forth for twenty minutes, each passing its own ID to every `run`. When the first agent fixes a colour and calls `start` with its ID to pick up the change, the second agent's session, with the state it built up, carries on untouched. Neither agent knows the other is there. When each finishes, it stops its own session.
