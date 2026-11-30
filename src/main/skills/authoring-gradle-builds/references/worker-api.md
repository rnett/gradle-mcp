# Worker API

Workers split a task action into independent units that Gradle can run in parallel or in isolation. The API and its isolation options are in `gradle_docs(path="userguide/worker_api.md")`. Use workers when parallelism or isolation solves a measured problem; a small sequential action is simpler without them.

## Shape

```kotlin
abstract class ProcessFilesTask @Inject constructor(
    private val workers: WorkerExecutor,
) : DefaultTask() {
    @get:InputFiles
    abstract val inputFiles: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun process() {
        val queue = workers.noIsolation()
        inputFiles.files.forEach { file ->
            queue.submit(ProcessFileWork::class.java) {
                inputFile.set(file)
                outputFile.set(outputDir.file(file.name + ".out"))
            }
        }
    }
}

interface ProcessFileParameters : WorkParameters {
    val inputFile: RegularFileProperty
    val outputFile: RegularFileProperty
}

abstract class ProcessFileWork : WorkAction<ProcessFileParameters> {
    override fun execute() {
        // independent, thread-safe work on parameters.inputFile
    }
}
```

## Gotchas

- Everything a work action needs arrives through its `WorkParameters`. Captured variables, `Project`, extensions, `layout` and mutable collections don't belong in it, and parameters must be serializable values, not services, streams or model objects.
- Gradle waits for submitted work before the task finishes. Don't add your own executor, thread or join, and don't assume submission order is execution order.
- Each action writes its own output path under outputs the task declares; two actions writing one file or appending to one stream race.
- Undeclared reads (`System.getenv`, files outside the parameters, resolving a configuration) inside an action are invisible to up-to-date checks and the build cache, just as in a task action.
- Classloader- and process-isolated actions can't consume a build service directly; pass what they need as parameters, or use `noIsolation()` where that is safe. A build service, not a worker, is the place for a build-scoped shared resource ([Advanced Configuration](advanced-configuration.md)).

## Choosing the isolation

| Mode | Use when | Cost |
|---|---|---|
| `noIsolation()` | The work is stateless, thread-safe and fine on the task's classpath | Lowest; a leak or unsafe global affects the daemon |
| `classLoaderIsolation { classpath.from(...) }` | The work needs a classpath separate from Gradle's or another worker's | Classloader memory; still inside the daemon JVM |
| `processIsolation { forkOptions { maxHeapSize = "512m" } }` | The work needs its own JVM arguments or heap, or must not take the daemon down | A JVM per active worker process; set a memory budget |

Process isolation per trivial item exhausts memory, and isolation doesn't fix a race or an undeclared input; fix those at the root.
