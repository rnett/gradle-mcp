# Invariants

Rules the code holds that reading one file won't show you. Each says why, so you can tell when it no longer applies.

## Server and tools

- **Koin contexts are always local.** Build the graph with `koinApplication` (`DI.kt`); never call `startKoin`. Every server instance and every test fixture owns its own graph, and a global context would be shared by all of them in one JVM.
- **Registration and teardown use the same component list.** The list of `McpServerComponent`s is built once, bound in Koin, and the same list is closed at shutdown, SDK server first and then each component, each in isolation. Building it twice lets test-bound components drift between what was registered and what gets closed.
- **Tool handlers run inline and let cancellation through.** A handler runs in the SDK's coroutine: no detached jobs, no registry of running calls. Catch with `runCatchingExceptCancellation`, never a plain `runCatching`, so a client's cancel reaches the work.
- **A long call never blocks another on the same connection.** A `gradle` call that runs for minutes must not hold anything `query_build` or `wait_build` needs, since agents check on builds while others run.
- **Capture the request context before suspending.** The tool adapter takes the SDK's `RequestHandlerExtra` once, before any suspension, because the progress pipeline's scope doesn't inherit the handler's coroutine context and notifications would lose their request.
- **Progress producers never throttle.** Services report every update; only the per-call notification pipeline samples and drops. The pipeline uses no `synchronized` and no `CoroutineStart.UNDISPATCHED` (its tests check), and sends nothing without a progress token or after the call returns.
- **Enum schemas get an injected `"type": "string"`.** schema-kenerator emits enums without a type, which the SDK rejects (`McpContext.kt`).
- **The log never holds where secrets sit.** No log call in the server or the REPL worker, at any level, writes an environment's values, a property, JVM argument or command line the agent passed, a build's or a snippet's output, or a snippet's code or value. A tool call is logged by its tool and its argument names, never the arguments, since a generic line can't tell which of them hold such values; environment variables are logged by name. A path the server works with may be logged wherever it came from, such as the JDK it took from `JAVA_HOME`, and exceptions are logged as they are. Developers attach this log to issues, and a token can sit in any of those under any name (the server decision "The log keeps out where secrets sit").
- **Tool docs are generated.** `docs/tools/*.md` is written from the registered tools by `:updateToolsList`, and `check` fails through `verifyToolsList` when they differ.

## Builds

- **Build state is written from many threads.** Tool handlers, Tooling API progress listeners (concurrent under `--parallel`), the per-stream output writers and `query_build` readers all touch a running build. Shared build state uses concurrent collections and atomics, with `computeIfAbsent` and never `getOrPut`, which isn't atomic.
- **Each output stream has exactly one writer thread.** The Tooling API delivers each stream on one dedicated thread, so `LineEmittingWriter` is deliberately unsynchronised. Don't share a writer between streams.
- **No `String.lines()` on hot paths.** Console scanning and stdout parsing walk the text by index, because splitting allocates a list for every chunk of output, and that garbage adds up on the paths that see every line.
- **Init scripts talk to the server through marked stdout lines.** Lines are `[gradle-mcp] [category] ...` (plus markers like `[MCP-BUILD-SCAN]` and `[MCP-CC-REPORT]`), parsed field by field. Changing a format means changing the script and the parser together.
- **The task-output listener is registered only in the root build** (`gradle.parent == null`). In a composite build every included build runs the init script, and each would otherwise duplicate the output.
- **The server never opens a configuration-cache report.** It passes the path through, so it has no dependency on the report's format.

## Dependencies and the source cache

- **The init script and the server narrow a report the same way**. The init script cuts what it prints to what was asked; the server narrows a kept report on its own to answer a narrower question, so for the same question both must give the same answer, which tests compare. Its regex helpers duplicate the server's on purpose, because the init script runs across Gradle's classloader boundary and can't share code. The not-found, no-candidates and no-match messages come only from the init script: when narrowing a kept report would need one, the server runs Gradle instead.
- **A kept report answers only while the build's files match its snapshot**. The snapshot is taken before Gradle starts, so an edit made during the run leaves the report stale at once; whatever the snapshot doesn't cover is the agent's `fresh`. Only `inspect_dependencies` keeps reports or runs a whole-build report; the frozen source tools' runs keep the init script's strict behaviour, which `SourcesService` relies on.
- **Update data never answers a new question**. A kept report answers a question with an update check only as a later page of exactly that question. A plain question answered from a report made with an update check sees it with the update data taken out first, so the version filter matches the version in use.
- **A failure to resolve the build classpath never fails the report.**
- **The sources path resolves Kotlin Multiplatform's internal metadata configurations**, which user-facing reports hide, because finding a platform artifact's common sibling needs them. Platform artifacts wait for their common sibling, which is processed first.
- **A cache entry is valid only with its completion marker.** An entry without `.base-completed` is cleared and rebuilt by whoever finds it. Write into a temporary directory and move it into place.
- **Locks are taken in one order:** the in-process mutex for the key (one of 64 shared mutexes, picked by the key's hash), then the entry's shared base lock, then the exclusive per-provider index lock. Taking them in another order can deadlock across processes.
- **Never re-take a file lock you already hold.** OS file locks aren't re-entrant per coroutine; a second attempt spins until the timeout.
- **File locks go through `FileLockManager`, which opens one channel per file in the JVM.** On Linux and macOS closing any channel on a file releases every lock the process holds on it, so a waiter or probe in the same server that opened its own channel would silently free the holder's lock. `FileLockManager` doesn't open a channel on a file while another caller in the JVM has one open; it waits, or a probe is denied. The in-process mutex still comes first (per key in the source cache, per Gradle version in the docs cache), so waiters in the server queue instead of polling against the lock's timeout.
- **Release the OS lock before waiting.** Code that has to wait drops the file lock, delays, and re-checks, so other processes aren't blocked while it sleeps.
- **Lock waits end in an error, not a hang.** File locks time out (60 seconds) and say which lock they failed on, so an agent can retry. A version's docs lock waits ten minutes instead, because the call holding it downloads and indexes a whole docs archive under it, and the download alone may take five minutes.
- **Filters never reach cache identity.** A dependency filter is part of the scope tree's key only; artifact entries are keyed by content.
- **Format changes bump a version.** A change to the cache layout bumps `CAS_VERSION`, and a change to an index bumps that provider's index version; older versions are deleted or re-indexed rather than read.
- **`jdk/sources` is reserved.** A dependency whose path would land there is rejected when the scope tree is built.
- **A missing JDK `src.zip` never fails a call.** It's skipped with a warning that doesn't print the path.

## Project runtime

- **Snippets see only the project's classpath and the REPL's API**. Snippets compile against the classpath the server sends, which is the project's (plus a plain kotlin-stdlib for a Java-only project), and the small API jar the worker adds, with the compiler's own stdlib and reflect turned off by `-no-stdlib` and `-no-reflect`. The snippet class loader asks the worker only for the API's package, and its parent is the JDK's platform loader (the extension loader on Java 8). Any wider fallback lets the worker's own stdlib, coroutines, serialization and reflect reach snippets, which then compile against what the project lacks and fail at run time with loader-constraint errors. The API jar is compiled at a language version one minor above the REPL's floor (2.3 for a floor of 2.2), because a compiler reads Kotlin metadata only up to one minor past its own, and the metadata version follows the language version.
- **The REPL API that differs between Kotlin releases is reached in one place**, `KotlinReplApi`. The worker is compiled against the catalog's Kotlin but runs against the compiler of every supported release, so the rest of its code may call only REPL API that is binary-identical across them, and the snippet history class stays compiled against the newest Kotlin, so it implements every abstract method any release declares. A call that changed between releases is made by reflection for the older releases, in the one place that creates the compiler and evaluator; the REPL tests on each supported release line catch a call that slips past.
- **The REPL tests run on every Kotlin line the REPL supports**. Each supported release line has its version in the catalog (`kotlinLine22` and on, beside `kotlin`) and a subclass of `KotlinLineReplIntegrationTest`. Supporting a new line, or dropping one from the floor, changes that list in the same change; a line without tests is one a Kotlin bump can break unseen. A unit test fails when `kotlin` reaches a new line before the line it left has a version of its own, so Renovate's bump can't merge until it does (`KotlinLinesCatalogTest`). Raising the floor raises the API module's language version with it.

## Native code

- **The tree-sitter library is never unloaded.** It's mapped in a global automatic arena for the life of the JVM, because unloading it caused native crashes. Parsers and queries are freed only by the GC's cleaner.

## Tests

- **Close every real Gradle provider** with `use` or `finally`, so its connections are released.
- **A test JVM holds the Tooling API open until it exits**. When a JVM's last Gradle connector disconnects, the Tooling API stops every daemon that JVM started. Providers close after each class or test, so `SharedTestInfrastructure` holds one connector that never connects, from its first use until its exit hook releases it. Without it, each close throws away the fork's warm daemons and the next test starts new ones.
- **Nested test builds share one daemon identity.** `TestGradleProvider` fills in the test worker's JDK and a canonical set of JVM arguments when a test gives no `javaHome`, so builds on the developer's Gradle user home reuse one daemon pool per machine, and it never overwrites an explicit `javaHome`. A class with its own test Gradle user home has its own daemon registry, and so its own daemons. The short idle timeout is passed as a launcher argument, because the `org.gradle.jvmargs` and `gradle.properties` routes were measured not to reach the daemon.
- **A shared provider is never closed per test.** Real providers and source services are class-scoped where tests share them, and closing one is terminal.
- **Real providers, not relaxed mocks, for anything that resolves a project environment.** REPL environment resolution relies on a real Gradle build.
- **Wait on signals, not time.** Use `backgroundScope`, completion signals and real-time `runTest` timeouts (the server fixture hops to `Dispatchers.Default`); a `delay()` to order events is a race.
- **The MCP fixture is the SDK's.** Tests pair server and client over the SDK's `ChannelTransport` and never reach into the SDK or the server by reflection.
- **Unit tests don't touch the network.** Downloads are faked, as `GradleSourceService`'s tests do with a mocked `HttpClient` serving a small zip.
- **Server code that branches on the OS has a test tagged `os`**. A branch on `OS`, or a call to one system's own program such as a shell or `cmd.exe`, gets a test that fails on that system when the branch breaks, tagged `os`. CI runs those tests on Windows and macOS (`osTest`) and everything else on Linux only, which keeps the runs on the other systems light (the user's call, 2026-12-05), so an untagged test never runs there. The frozen source tools are the exception.
- **`integrationTest` runs 4 forks locally and 3 on CI**. Each fork keeps its daemons, so the fork count sets the peak number of test daemons: with 8 forks a run peaked at 9 (2026-11-30). `treeSitterTest` starts no Gradle builds and keeps 8 and 3.

## Shipped skills

- **A new skill is registered in `UpdateSkills.DESCRIPTIONS`** and the docs list refreshed with `:updateSkillsList`. `verifySkillsList` checks names, description lengths and the docs list. The task isn't part of `check`, but `UpdateSkillsTest` runs the same check inside `:test`, so a description that drifts from `DESCRIPTIONS`, overflows its limit or isn't in the docs list fails the tests.
- **Each material skill change bumps its `metadata.version`**, minor for substantive guidance, so installed copies can be told apart.
- **`afterEvaluate` appears in skills only as a prohibition**, or with an `afterEvaluate-justification:` marker naming the ordering constraint that needs it.
