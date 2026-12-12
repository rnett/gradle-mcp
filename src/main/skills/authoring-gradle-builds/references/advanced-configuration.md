# Advanced Configuration

Service injection, build services, value sources, and build logic the configuration cache can store. Lazy properties themselves are in [Managed Types and Providers](managed-types-and-providers.md), cross-project isolation in [Modules and Settings](modules-and-settings.md).

- [Service injection](#service-injection)
- [Build services](#build-services)
- [Value sources](#value-sources)
- [Configuration-cache requirements](#configuration-cache-requirements)
- [Enabling and debugging the configuration cache](#enabling-and-debugging-the-configuration-cache)

## Service injection

Gradle supplies its services through `@Inject`, on a constructor or an abstract getter, to tasks, plugins, extensions and work actions. The ones build logic needs most:

| Service | For |
|---|---|
| `ObjectFactory` | Managed properties, nested managed objects, `named(...)` values |
| `ProviderFactory` | Gradle properties, environment and system-property providers, value sources |
| `ProjectLayout` | Project and build directories as lazy file providers (project scope only) |
| `ExecOperations` | Running processes from a task action |
| `FileSystemOperations` | `copy`, `sync`, `delete` from a task action |
| `ArchiveOperations` | `zipTree`, `tarTree` from a task action |

```kotlin
abstract class GenerateReportTask @Inject constructor(
    private val exec: ExecOperations,
) : DefaultTask() {
    @get:Input
    abstract val reportName: Property<String>

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun generate() {
        exec.exec { commandLine("report-tool", "--name", reportName.get(), "--output", reportFile.get().asFile) }
    }
}
```

- A plugin may use `Project` in `apply` to register extensions and tasks; nothing that runs later (a task action, a work action, a value source) may hold `Project`, `Task`, a live extension or another model object. `doLast { project.exec { } }` and `project.file(...)` in an action are the usual offenders.
- Which services exist depends on the object's scope: `ProjectLayout` isn't available in a work action or a settings plugin. The list per scope is in `gradle_docs(path="userguide/service_injection.md")`.
- Inject only public services. Constructing a Gradle service yourself, or depending on an `.internal` type, compiles today and breaks on an upgrade without a deprecation.

## Build services

A build service holds state or a resource shared by tasks across the build: a server, a client, a cache, a lock.

```kotlin
abstract class ReportServer : BuildService<ReportServer.Params>, AutoCloseable {
    interface Params : BuildServiceParameters {
        val endpoint: Property<String>
    }

    private val client = ReportClient(parameters.endpoint.get())
    fun publish(report: String) = client.publish(report)
    override fun close() = client.close()
}

val reportServer = gradle.sharedServices.registerIfAbsent("reportServer", ReportServer::class) {
    parameters.endpoint.set(providers.gradleProperty("reportEndpoint"))
    maxParallelUsages.set(1)
}

abstract class PublishReportTask : DefaultTask() {
    @get:ServiceReference("reportServer")
    abstract val server: Property<ReportServer>

    @TaskAction
    fun publish() = server.get().publish("report from $path")
}
```

- `registerIfAbsent` returns a provider; the service is created when a task first needs it, not at registration, and `close()` runs once the last user is done, not right after registration.
- A task that uses the service declares it, with `@ServiceReference` on its property or with `usesService(provider)` when the property is `@Internal` and set by hand. Without that declaration Gradle can't honour `maxParallelUsages` or keep the service alive for the task.
- `maxParallelUsages` caps concurrent users. Leave it unset only when the service and everything it wraps are thread-safe; otherwise its state needs its own synchronization.
- A service is not a task input. Output-affecting state kept in it is invisible to up-to-date checks and the build cache.
- Classloader- and process-isolated work actions can't use a build service directly.

Details: `gradle_docs(path="userguide/build_services.md")`.

## Value sources

When configuration has to read the outside world (an environment variable, a system property, a file, a command's output), the read goes through a provider so the configuration cache records it as an input. For environment variables, system properties and Gradle properties, `providers.environmentVariable(...)`, `providers.systemProperty(...)` and `providers.gradleProperty(...)` already do that. A `ValueSource` is for the rest, such as a computed value or a command's output:

```kotlin
abstract class GitBranch @Inject constructor(
    private val exec: ExecOperations,
) : ValueSource<String, GitBranch.Params> {
    interface Params : ValueSourceParameters {
        val repoDir: DirectoryProperty
    }

    override fun obtain(): String {
        val out = ByteArrayOutputStream()
        exec.exec {
            commandLine("git", "branch", "--show-current")
            workingDir(parameters.repoDir.get().asFile)
            standardOutput = out
        }
        return out.toString().trim()
    }
}

val branch = providers.of(GitBranch::class) { parameters.repoDir.set(layout.projectDirectory) }
```

- Once configuration has queried it, `obtain()` runs again on every later build to decide whether the cached entry still holds. Keep it fast and its result stable, or every build reconfigures.
- Everything the result depends on goes into the parameters. A read the parameters don't name (another file, the clock, the network) changes the result without invalidating the cache entry, so a reused configuration carries a stale value.
- Wire the provider into task properties rather than calling `get()` on it during configuration, unless configuration itself needs the value.
- `System.getenv`, `System.getProperty` or a file read in a build script bypasses all of this: under the configuration cache the value is frozen at store time.
- `@UntrackedTask(because = "...")` is for a task whose files Gradle genuinely can't track, not a way to hide an undeclared read.

API: `gradle_docs(query="tag:javadoc ValueSource")`.

## Configuration-cache requirements

The configuration cache serializes the task graph after configuration and, on a hit, runs tasks without configuring anything. Anything that relies on configuration code running, or on live model objects at execution time, therefore breaks:

- Tasks and the objects they reference can't hold `Project`, `Task`, `Settings`, `Gradle`, `SourceSet`, `Configuration` or anything that refers back to them. Store `Property`, `Provider`, `RegularFileProperty`, `DirectoryProperty` or `FileCollection` values instead.
- Mutable objects shared between tasks are deserialized as separate copies, and a Kotlin `object` or `companion object` holding mutable state loses it too: from Gradle 9.8 only the singleton's identity is restored on a hit, not its state. Share state through a build service.
- Build listeners registered at configuration time (`BuildListener`, `TaskExecutionListener`, `gradle.taskGraph.afterTask`, `gradle.buildFinished`) are a configuration-cache problem and don't fire on a hit. Observe task results from a build service registered with `BuildEventsListenerRegistry`, and run end-of-build logic as a dataflow action (`FlowAction`, incubating, `gradle_docs(path="userguide/dataflow_actions.md")`).
- External reads go through providers or value sources (above). Secrets read that way end up in the cache entry, which Gradle encrypts; keep them out of task outputs and logs anyway.
- A custom subclass of a standard collection or map in a task field is restored as the plain standard type; Gradle 9.7 deprecates it and Gradle 10 makes it an error. Use the standard type and keep extra data in separate fields.

The full list and the replacement for each pattern: `gradle_docs(path="userguide/configuration_cache_requirements.md")`.

## Enabling and debugging the configuration cache

Turning the cache on for a build is a setting: `org.gradle.configuration-cache=true` in `gradle.properties`, which this skill writes once the build is compatible (Use the Configuration Cache: `gradle_docs(path="userguide/best_practices_performance.md#use_configuration_cache", version="current")`). Trying it with `--configuration-cache` on one run, and reading what a run reports, are `using-gradle`'s.

Each problem is reported with the code location that caused it, and Gradle writes an HTML report with the path to the offending object; fix from that report. `--configuration-cache-problems=warn` lets a migration see every problem in one run, but the entry is discarded, so it is not a compatible state. In TestKit, run functional tests with `--configuration-cache` so a plugin's compatibility is tested, not assumed. Gradle 8.1 made the configuration cache stable; on 7.x and 8.0 it is pre-stable, and compatibility there needs testing on that version. Background: `gradle_docs(path="userguide/configuration_cache_debugging.md")`, `gradle_docs(path="userguide/configuration_cache_enabling.md")`.
