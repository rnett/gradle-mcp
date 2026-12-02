# Custom Tasks

Registering tasks, declaring what they read and write, and wiring them together. The input and output annotations are in `gradle_docs(path="userguide/incremental_build.md")`, and where they go on a Kotlin property is in this skill's gotchas; background is `gradle_docs(path="userguide/task_configuration_avoidance.md")` and `gradle_docs(path="userguide/best_practices_tasks.md")`.

## Registration stays lazy

```kotlin
@CacheableTask
abstract class GenerateReportTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val sourceFile: RegularFileProperty

    @get:Input
    abstract val format: Property<String>

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun generate() {
        reportFile.get().asFile.writeText("${format.get()}: ${sourceFile.get().asFile.readText()}")
    }
}

tasks.register<GenerateReportTask>("generateReport") {
    group = "reporting"
    description = "Generates a report from input.txt."
    sourceFile.set(layout.projectDirectory.file("input.txt"))
    format.set("plain")
    reportFile.set(layout.buildDirectory.file("reports/report.txt"))
}
```

`tasks.register`, `tasks.named` and `withType<T>().configureEach` configure a task only when it is needed. `tasks.create`, `getByName`, `withType<T> { }` without `configureEach`, and iterating `tasks` realize every matching task during configuration, which costs every build, including the ones that never run it. Configuration code wires providers (`set`, `map`, `flatMap`, `from`, `into`) and reads values only in the task action; resolving a configuration or doing file or process work while registering a task runs it on every build. Use `pluginManager.withPlugin(...)` to react to another plugin, never `afterEvaluate` (see Avoid `afterEvaluate`: `gradle_docs(path="userguide/best_practices_general.md#avoid_after_evaluate", version="current")`, and Do not call `get()` on a Provider outside a Task action: `gradle_docs(path="userguide/best_practices_tasks.md#avoid_provider_get_outside_task_action", version="current")`).

Give every custom task a `group` and a `description` that says what it produces: the task list is how people and agents find it (Group and describe custom Tasks: `gradle_docs(path="userguide/best_practices_tasks.md#group_describe_tasks", version="current")`).

## Inputs, outputs and the build cache

- Every value the action reads is an input and every file it writes is an output. An undeclared read (an environment variable, wall-clock time, the network, a file outside the inputs) makes up-to-date checks and cache hits wrong without any error.
- A task action reaches the build only through declared properties and injected services (`ExecOperations`, `FileSystemOperations`, `ArchiveOperations`, see [Advanced Configuration](advanced-configuration.md)). `project.file(...)`, `project.exec { }` and `task.project` in an action break the configuration cache.
- `@CacheableTask` is a promise that the outputs are a pure function of the declared inputs. A task that breaks it serves wrong outputs to everyone sharing the cache. Mark a task that can't keep it `@DisableCachingByDefault(because = "...")` (rationale: `gradle_docs(path="userguide/best_practices_tasks.md#use_cacheability_annotations", version="current")`).
- Path sensitivity decides whether file paths enter the cache key: `NONE` for a single file whose content is what matters, `RELATIVE` for directories whose layout matters. The default, absolute paths, misses the cache on every other checkout (rationale: `gradle_docs(path="userguide/best_practices_tasks.md#default_path_sensitivities", version="current")`).
- Give each task its own output path. Two tasks writing one directory defeat up-to-date checks and caching for both (rationale: `gradle_docs(path="userguide/best_practices_tasks.md#use_unique_output_files_and_directories", version="current")`).

## Dependencies and ordering

Data flow comes from wiring: when a task input is set from another task's output provider, Gradle infers the dependency, so `dependsOn` between tasks that exchange files is a sign of a missing input. Keep `dependsOn` for lifecycle tasks that aggregate others and for the rare edge that can't be inferred.

- `mustRunAfter` and `shouldRunAfter` order tasks that are both in the graph without pulling either in; `shouldRunAfter` gives way to avoid a cycle.
- A `finalizedBy` task runs even when the finalized task fails or is skipped, so it fits cleanup and reporting, not producing data.
- `onlyIf` is for cheap, deterministic checks; it doesn't replace input modeling.

## Incremental actions

```kotlin
@get:Incremental
@get:InputFiles
@get:PathSensitive(PathSensitivity.RELATIVE)
abstract val inputFiles: ConfigurableFileCollection

@TaskAction
fun execute(inputChanges: InputChanges) {
    inputChanges.getFileChanges(inputFiles).forEach { change ->
        if (change.changeType == ChangeType.REMOVED) { /* delete its output */ } else { /* process change.file */ }
    }
}
```

`InputChanges.isIncremental` is false on a first run or after outputs changed, and then every file is reported as added, so the action has to handle a full rebuild too. Comparing timestamps yourself bypasses all of this and breaks on cache restores.
