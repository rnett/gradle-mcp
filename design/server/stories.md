# Server stories

## The first setup story

A developer wants their coding agent to stop shelling out to `./gradlew`. They have JDK 21 and jbang installed, so they add the `gradle` entry from the README to their MCP client's config, running `jbang run --quiet --fresh gradle-mcp@rnett`, and set `GRADLE_MCP_PROJECT_ROOT` to the repository they work in most. They restart the client. On the next session the agent sees the server's instructions, which tell it to use these tools for Gradle work and which Gradle release is current. The developer asks it to run the tests, and it calls the `gradle` tool without naming a project root. Then they ask it to install the Gradle skills (the [skill install story](../skills/stories.md#the-skill-install-story)).

## The shared server story

A developer runs several agents at once against different checkouts. Instead of each client launching its own process, they start one server with `server` and point every client at it on port 47813. Each agent passes its own `projectRoot` on every call. All of them share one source cache under `~/.mcps/rnett-gradle-mcp`, so a library one agent has already downloaded and indexed is ready for the others.

## The interrupted call story

An agent starts a dependency report on a large build, realises it asked for the wrong project, and the client cancels the call. The call ends, no more progress notifications arrive for it, and the agent's next call, with the right project, runs normally.
