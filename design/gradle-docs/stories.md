# Gradle docs stories

## The version-correct answer story

The developer's project is on Gradle 8.10 and they ask the agent to add a test suite with the JVM test suite plugin. The agent searches `gradle_docs` for `tag:userguide jvm test suite`, passing the project root and no version, so it gets the 8.10 user guide. It reads the one section it needs by page path and fragment, and writes the DSL as 8.10 has it, not as the latest release does.

## The upgrade sitting

The developer wants to move a build from Gradle 8.14 to 9.9.3 in an evening. The wrapper still says 8.14, so the agent names 9.9.3 on its `gradle_docs` calls. The first one waits while the 86 MB docs archive downloads and is indexed, with progress showing; after that, each call is quick. Over the evening it makes a dozen or so: a `tag:upgrading` search for the guide to upgrading from 8.x, the sections on removed APIs and changed defaults read one fragment at a time, the DSL reference page for each type the build configures the way the guide warns about, and the release notes. Each one it checks against the build files before changing anything.

Two things slow it down. A broad search for `configuration cache` shows twenty hits and says there are more, with the offset to read the next ones, so it narrows the search by tag rather than paging through them all. And when it names `9.2` to see which release changed a default, the call fails, because 9.x releases carry a patch number, and the error says to name `9.2.0`; `9.2.0` works, at the cost of another whole archive. Every page and search result opens by naming the version it's for, so a page read in the middle of the sitting can't be mistaken for the 8.14 docs it read earlier. Once it has changed the wrapper, it runs the build and asks for its problems to find what the guide didn't mention (the [broken build story](../builds/stories.md#the-broken-build-story)). From then on, calls that pass the project root get the 9.9.3 docs without naming a version, straight from the cache.

## The offline story

The developer is on a train. The server starts, can't reach `services.gradle.org`, and uses the Gradle version it was built with as "latest stable", which its instructions say plainly, and so does each docs result that falls back on it. Docs requests that name the project root still get the wrapper's version, from the local cache if it was fetched before.
