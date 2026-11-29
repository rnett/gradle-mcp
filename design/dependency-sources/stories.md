# Dependency sources stories

## The unfamiliar API story

The agent has to call a Ktor client API it half remembers. It searches declarations for `HttpRequestRetry` in `:app`'s main source set, filtered to `io\.ktor:.*`. The first call takes a while: Gradle resolves the dependencies, and the Ktor artifacts are downloaded and indexed. It gets one hit, reads the file, follows a parameter type into another class in the same artifact, and then into `java.time.Duration` under `jdk/sources`. It writes the call against what it read. Its next dozen lookups in the same scope come back at once.

## The library research sitting

The developer asks how a serialization library handles polymorphism, to decide whether to adopt it. Over half an hour the agent lists the library's packages by dotted name, searches full text for `classDiscriminator` and reads the five places it appears, searches declarations for everything under `kotlinx.serialization.json.internal.*`, and finds a `META-INF` service file with a glob. That's about forty calls against one scope. Only the first one asked Gradle anything, and every result fit on a page or two.

## The how does Gradle do it story

The agent wants to know exactly when Gradle decides a task is up to date, for a custom task it's writing. It searches Gradle's own source for the classes behind up-to-date checks, reads the implementation, and follows it to where execution history is stored. It uses Gradle's own source rather than a project scope, since no project depends on Gradle's internals.

## The plugin behaviour story

A third-party plugin registers a task with surprising inputs. The agent reads that plugin's source in the project's `:buildscript` scope, finds where the task is configured, and sees the input it needs to set. Ordinary project scopes never show the plugin, so searches over the app's own dependencies aren't cluttered by it.

## The after a dependency bump story

The agent updates a library's version and then searches for a class that only exists in the new version, and doesn't find it: the scope's tree is from before the bump. It calls again with `fresh`, Gradle resolves the new version, and the class is there. It doesn't use `forceDownload`, which would re-download everything for no reason.
