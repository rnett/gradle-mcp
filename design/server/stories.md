# Server stories

## The first setup story

A developer wants their coding agent to stop shelling out to `./gradlew`. They have JDK 21 and jbang installed, so they add the `gradle` entry from the README to their MCP client's config, running `jbang run --quiet --fresh gradle-mcp@rnett`, and set `GRADLE_MCP_PROJECT_ROOT` to the repository they work in most. They restart the client. On the next session the agent sees the server's instructions, which tell it to use these tools for Gradle work and which Gradle release is current. The developer asks it to run the tests, and it calls the `gradle` tool without naming a project root. Then they ask it to install the Gradle skills (the [skill install story](../skills/stories.md#the-skill-install-story)), unless their agent already has them from the server (the [skills that come with the server story](../skills/stories.md#the-skills-that-come-with-the-server-story)).

## The shared server story

A developer runs several agents at once against different checkouts. Instead of each client launching its own process, they start one server with `server` and point every client at it on port 47813. Each agent passes its own `projectRoot` on every call. All of them share one source cache under `~/.mcps/rnett-gradle-mcp`, so a library one agent has already downloaded and indexed is ready for the others.

## The working day story

A developer works through the day in their terminal client, which launches the server over stdio. In the morning the client starts it; a release came out overnight, so jbang fetches it first and this start takes a little longer. The server's instructions name the current Gradle release, and the agent's first build runs on the default project without naming it. Over the day the agent makes a couple of hundred calls, builds, dependency reports and source reads, most on the default project and some on a second repository the developer asks about, where it passes `projectRoot`.

Things go wrong along the way. A build needs an SDK path the developer set in their shell profile after the client started, so it isn't in the server's environment; the agent reruns the build reading a fresh shell's environment instead. The developer restarts the client to change a setting, and afterwards the agent asks for the tests of a build it ran before the restart: it's told the Build ID is unknown, so it runs the build again. In the afternoon the VPN drops. The next start can't reach Maven Central or `services.gradle.org`, so jbang starts the release it already has, and the instructions say the latest Gradle version is the server's own. In the evening the developer closes the client, and the server exits, stopping the background build and the REPL session the agent had left running.

## The interrupted call story

An agent starts a dependency report on a large build, realises it asked for the wrong project, and the client cancels the call. The call ends, no more progress notifications arrive for it, and the agent's next call, with the right project, runs normally.
