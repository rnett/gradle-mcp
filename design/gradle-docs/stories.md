# Gradle docs stories

## The version-correct answer story

The developer's project is on Gradle 8.10 and they ask the agent to add a test suite with the JVM test suite plugin. The agent searches `gradle_docs` for `tag:userguide jvm test suite`, passing the project root and no version, so it gets the 8.10 user guide. It reads the one section it needs by page path and fragment, and writes the DSL as 8.10 has it, not as the latest release does.

## The Gradle upgrade story

The developer wants to move from Gradle 8.14 to 9.x. The agent searches `tag:upgrading` for the 9.0 upgrading guide, reads the sections on removed APIs, and checks each one against the build. Then it asks the [build](../builds/README.md) for problems after a trial run on the new wrapper to find what the guide didn't mention.

## The offline story

The developer is on a train. The server starts, can't reach `services.gradle.org`, and uses the Gradle version it was built with as "latest stable", which its instructions say plainly. Docs requests that name the project root still get the wrapper's version, from the local cache if it was fetched before.
