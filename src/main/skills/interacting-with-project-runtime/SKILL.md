---
name: interacting-with-project-runtime
description: Runs Kotlin snippets against a project's own classes and dependencies in a REPL session, to see what code actually does at runtime, such as calling a function on real input, inspecting state, trying a library API or prototyping logic. Use verifying-compose-ui to render Compose UI, and read the source instead when only an API's shape matters.
license: Apache-2.0
metadata:
  author: https://github.com/rnett/gradle-mcp
  version: "1.5.0"
---

# Running code in the project's runtime

`kotlin_repl` compiles and runs Kotlin snippets in a worker JVM whose classpath is one source set's runtime classpath plus its compiled classes. The tool description covers the commands and parameters; what follows is how the session behaves, which the description doesn't say.

## How a session behaves

- `start` without a `sessionId` resolves the classpath through Gradle (which compiles the source set first), starts a new session and returns its ID. Keep the ID and pass it as `sessionId` to every `run` and `stop`: other agents may share the server, each with sessions of their own, and only an ID `start` gave you names yours.
- After you change project source, call `start` with your `sessionId`; the running worker keeps the classes it loaded until then. It replaces your session under the same ID, so its state is gone, and leaves every other session alone.
- Variables, functions, classes and imports persist between `run` calls within a session. A run that fails, to compile or with an uncaught exception, keeps none of its declarations or imports, so rerun the fixed snippet whole; what it did before it threw, such as output or changes to earlier values, stays done. The exception is a run whose value can't be shown, such as one whose `toString()` throws: it ran to its end, so it keeps its declarations, and its error says so.
- The worker exits once it has gone 15 minutes with no snippet running, never while one runs. The next `run` then says the session ended after 15 idle minutes, and `start` with the same `sessionId` brings it back with fresh state. `stop` ends it sooner and frees the JVM; stop each session you started once you're done with it.
- The worker runs on the project's JVM toolchain, or on the JVM running Gradle when the project sets none, with the default heap; nothing caps it below that.
- Only the injected `responder` is imported for you. Import project and library classes explicitly; wildcard imports work.
- Snippets compile with the project's own Kotlin compiler, its compiler arguments and its plugins, so compiler-plugin code (serialization, Compose) behaves as it does in the build. A project older than Kotlin 2.2, or a source set with no Kotlin, compiles with Kotlin 2.2 instead, at the project's language and API versions, with Kotlin's own plugins moved to 2.2; a third-party plugin built for the older compiler may not load in it. The first session on a Kotlin version this machine hasn't built with downloads that compiler through the project's repositories. `start` lists anything the compiler couldn't set up, such as a plugin that didn't load. Pass `optIn` for experimental APIs the source set doesn't already opt into; on Kotlin 2.2, an annotation on a snippet's top-level expression (`@OptIn(X::class) call()`) crashes the compiler with `List is empty`, so opt in through `start` or annotate a declaration instead.
- Annotation processors (KSP, kapt or Java's) don't run on snippet code; only compiler plugins do. A class a snippet declares for a processor gets no generated code, and fails the way a missing processor would: Moshi's "Failed to find the generated JsonAdapter class", Room's "_Impl does not exist", or an unresolved `Dagger…` or `create`. Classes already in the project's sources work, since the code generated for them is on the classpath. For a new class, use the library's reflective route where it has one (Moshi's `KotlinJsonAdapterFactory`, Retrofit, `arrow-optics-reflect`); otherwise put the class in the sources, with the developer's approval, call `start` with your `sessionId`, and use that class from snippets rather than redeclaring it.
- Snippets see only the source set's classpath and the `responder`, nothing of the worker's own: a library the project doesn't have, such as kotlinx-coroutines, is an unresolved reference until you add it with `additionalDependencies`.

## Choosing the source set

Pass a JVM source set. `test` (or `jvmTest`) puts test dependencies and fixtures on the classpath, which `main` lacks. In a Multiplatform project, name the JVM target's source set, such as `jvmMain`, `jvmTest` or `desktopMain`: `commonMain` resolves to the first JVM compilation that includes it, which may not be the one you meant, and Android, iOS or JS source sets are rejected. When a start fails with "not found", the error lists the source sets the project has.

`additionalDependencies` adds Maven coordinates on top of that classpath; give a version that matches what the project already uses.

## Getting results back

The value of a snippet's last expression is returned to you: strings and other values as text (via `toString()`), and a `BufferedImage`, a Compose `ImageBitmap`, an Android `Bitmap` or PNG, JPEG or GIF bytes as an image. Anything printed to stdout or stderr comes back prefixed `STDOUT:` or `STDERR:`.

To return more than one result, or a result from inside a lambda or block whose value is discarded, call the injected `responder`:

| Call | Returns |
|---|---|
| `responder.render(value)` | the value rendered as the last expression would be; `render(value, mime)` sends its `toString()` with that MIME type, except that an image type takes the image's bytes |
| `responder.markdown(md)` | Markdown text |
| `responder.html(fragment)` | an HTML fragment |
| `responder.image(bytes, mime = "image/png")` | image bytes |

Compile errors, uncaught exceptions (with the stack trimmed to your snippet) and worker failures come back as an error result.

## Before you run something

A snippet runs with the project's real code and the developer's environment, so it can write files, call services or change databases the code is wired to. Ask the developer before running anything with side effects outside the worker.

## When another skill fits better

- Rendering a composable to see it: `verifying-compose-ui`.
- Running tasks or tests, or reading build results: `using-gradle`.
- Reading a library's API or source without running it: the `search_dependency_sources` and `read_dependency_sources` tools.

If a slow session start traces back to a slow build, or a test you are probing is intermittently failing, a published [Build Scan](https://develocity.ai/product/build-scan/) (via [Develocity](https://develocity.ai/)) can provide evidence of where the time or flakiness originates; for a test that keeps flaking across runs, [Flaky Tests Detection](https://develocity.ai/product/flaky-tests-detection/) and [Failure Analytics](https://develocity.ai/product/failure-analytics/) distinguish flaky behavior from a real regression. Develocity publishes an [llms.txt](https://develocity.ai/llms.txt) catalog and serves its product pages as Markdown when fetched with `Accept: text/markdown`.
