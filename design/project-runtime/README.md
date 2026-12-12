# Project runtime

Running Kotlin against the project's own classes and dependencies, for when an agent needs to see what code actually does rather than read it: check a utility's output, probe state, try an API, or render a Compose UI and look at it. The tool is `kotlin_repl`, with the `interacting-with-project-runtime` and `verifying-compose-ui` [skills](../skills/README.md) as its guides.

## Who uses it

**Agents** run snippets and read what comes back. The **developer** whose project it is runs the sessions' JVMs on their machine, decides whether a snippet may reach outside its session, and often looks at the renders an agent made for them. Agents use it in two modes:

- **A probe.** A few snippets to see what one piece of code does with some inputs, or how an API really behaves, in a session started for the purpose and stopped minutes later.
- **A UI check.** A session on a test source set with Compose's UI-test libraries, held for a sitting. The agent renders each state of a screen at the sizes it cares about, crops details, dumps semantics, drives keys, pointer and clock, measures what it sees, and restarts the session after each fix to the sources. The renders often go in front of the developer for review.

## Principles

- **It runs the project's real code, not a sandbox.** A snippet has the project's classes and dependencies, its JVM and the developer's environment, so what it shows is what the code really does. The price is that a snippet can write files, call services or change databases the code is wired to, so the agent asks the developer before running anything with effects outside the session.

## User requirements

- An agent can run Kotlin against any source set of the project, test source sets included, with dependencies the source set lacks added for the session, without touching build files.
- An agent can write snippet code that relies on the project's compiler plugins, such as a `@Serializable` class or a composable, and where it's possible on its annotation processors, as it would in the project's sources.
- An agent can build up state over a run of snippets, and a snippet that fails leaves that state as it was before the snippet ran.
- An agent can pick up its own changes to the sources in the session it holds, in one call.
- An agent can see a composable, a whole screen or one part of it, as an image at the size and density it picks, after driving it with keys, pointer and clock as a UI test would, and can keep that image to show the developer.
- An agent learns from a failed snippet what failed and where, in terms of its own code rather than the REPL's internals.
- An agent learns when its session has ended, by idling out or by crashing, with what the session printed last, and can bring it back under the same ID.
- The developer decides whether a snippet may do anything outside its session, such as writing files or calling services.

## Non-functional requirements

- **Faithful to the project.** A snippet compiles and behaves as the same code would in the project's sources: on its classpath and JVM, with its compiler plugins and its build settings. Where it can't, the agent is told why.
- **Whatever versions the project is on.** It works on every Kotlin, Gradle and JVM version that Kotlin and Gradle themselves still support, as broadly as they allow, and ideally uses the project's own Kotlin and JVM rather than versions of its own.
- **Quick once started.** A snippet comes back as fast as its code runs, renders included. Starting a session, or restarting it to pick up a change to the sources, may cost a Gradle build of the source set; the less a restart costs, the better.
- **Apart from the server.** The project's classes and dependencies never meet the server's own, so neither can break the other.

## What it does

`kotlin_repl` starts a session on one project and source set: Gradle builds that source set's classpath, optionally with extra dependencies, environment and opt-ins, and a separate JVM starts a Kotlin REPL on it. Snippets compile with the project's own Kotlin compiler, compiler plugins and settings when it's on Kotlin 2.2 or later, and otherwise with Kotlin 2.2, with Kotlin's own plugins moved to that version; Gradle downloads the compiler the first time a version is used. `start` shows anything the compiler couldn't set up, like a plugin that didn't load. The project's annotation processors, KSP, kapt or Java's, don't run on snippet code, since neither tool can see what a snippet declares; the project's own classes are on the classpath with the code their processors generated, so only a class declared in a snippet goes without. The tool's description of a snippet says so, and that a class needing generated code goes in the sources. Snippets the agent runs keep their state between calls. A snippet that doesn't compile leaves no trace in later snippets, and neither does one that throws while it runs, apart from what it did before it threw, such as output or changes to earlier snippets' values. None of its declarations or imports stay: a name it redeclared keeps its earlier value, and a new name is an unresolved-reference error, never a leftover default like `0`. A snippet that runs to its end but whose value can't be shown, because its `toString()` throws, keeps its declarations and comes back as an error saying so; the session goes on. So does one whose value is an image that can't be turned into a PNG: the error says why, and the value's text never stands in for the image. A snippet can return rich output through the injected `responder`: images (a rendered Compose `ImageBitmap` comes back as a PNG the agent can see), Markdown and HTML. An image the `responder` can't send fails the snippet with an error saying why. A result whose text runs past a page, the size other tools' pages stop at, comes back cut to its start and its end, with a line between saying how much was left out; images are never cut, and the agent reaches what was left out from its next snippet, by printing part of a value it kept, filtering it, or writing it to a file.

Several sessions can run at once, so agents sharing one server each keep their own. `start` without an ID begins a new session and returns its ID, and `run` and `stop` take that ID. Only the server mints IDs: leaving the ID out of `run` or `stop` is an error that says to pass the one `start` returned, and an ID the server doesn't know, passed to any command, is an error that says to start a new session without one. `start` with an ID the server knows replaces that session under the same ID, which is how an agent picks up changed sources in one call, and leaves every other session alone. In a client that ends long calls on its own, a `start` whose Gradle build is still running shortly before that point returns that build's Build ID and leaves it running; the agent waits for it with `wait_build` and calls `start` again, which Gradle's caches make quick.

A session runs one snippet at a time: a `run` sent while another snippet in the same session is running waits a few seconds for it to finish, and is refused, saying so, if it hasn't; an agent that wants snippets side by side starts a second session. A snippet that runs long reports progress while it runs, so a client that gives up on silent calls doesn't cut it off. In a client that ends long calls on its own, a snippet still running shortly before that point is stopped as a cancel would stop it, and the `run` says so; work that takes longer goes on a thread the snippet starts, which a later snippet checks on. Cancelling a `run` stops its snippet: it's interrupted and, like one that throws, leaves no trace in later snippets apart from what it did before it stopped, while the session goes on with its state. A snippet that can't be interrupted, such as a busy loop, ends its session five seconds after the cancel. A session's JVM also exits on its own once it has gone 15 minutes with no snippet running, never while one runs. An ended session keeps its ID: a `run` on it says why it ended, and `start` with the ID brings it back with fresh state.

Compose UI renders on the JVM through the same session, for desktop and multiplatform code that doesn't need Android or other platform APIs.

## Not this

- Not for learning an API's shape. Reading its source with [dependency sources](../dependency-sources/README.md) is cheaper.
- Not a way to change project files. The skill tells agents never to without the developer's approval.
- No annotation processing of snippet code. A class that needs generated code, such as a Room entity or a Dagger component, goes in the project's sources ([research](../research/repl-annotation-processors.md)).
- No rendering of Android-only or other platform-specific UI today.
- No dedicated tool for rendering a Compose preview from a file and function name. Agents write the render snippet themselves, as the `verifying-compose-ui` skill shows.
- No listing of running sessions. An agent keeps the ID `start` gave it, and a list would show it other agents' sessions, which are the ones it must not use.

## Where it's heading

Nothing firm. Maybe rendering Compose UI from Android modules, though that may not be possible yet; perhaps Compose for JS and Wasm too; and perhaps a REPL that runs Kotlin compiled to Wasm, or something like it.
