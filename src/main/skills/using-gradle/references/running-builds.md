# Running Builds

## Background builds

Use `background: true` only for work that keeps running (a server, `--continuous`) or that you want to run in parallel with something else. The call returns a Build ID at once. `wait_build` blocks until a log line matches `waitFor` (a regex), a task named by `waitForTask` completes, or the build finishes; `query_build(buildId=ID)` shows progress without blocking, and `query_build()` with no arguments lists recent builds. Stop a background build with `gradle(stopBuildId=ID)` once you no longer need it, since it holds a daemon and its resources until then.

A continuous build (`--continuous`, in the background) reacts only to declared task inputs, so a change to an undeclared file or to external state doesn't trigger a rebuild. Wait for `"Waiting for changes"` with `wait_build` before acting on it.

## Task paths and options

Paths in `commandLine` follow Gradle's grammar: `test` (no leading colon) runs the task in every project that has it, `:test` runs it in the root project only, and `:app:test` in the `:app` project. Discover names before using them: `tasks` or `:<project>:tasks` lists task groups (`--all` adds tasks without a group), and `help --task <path>` gives a task's options and description. `--dry-run` (`-m`) shows which tasks would run, in order, without running them, which is the cheap way to check a selector.

Task options go after the task they belong to (`:app:test --tests com.example.UserTest`, `:app:run --args=--port=8080`); they are not global switches. Write full task names rather than abbreviations in anything that will be run again, since an abbreviation that is unique today can match a second task after a plugin change; if you meet one in an existing invocation, expand it with `--dry-run` before relying on it.

```json
{"commandLine":[":app:test","--tests=com.example.UserTest"]}
{"commandLine":["--dry-run","build"]}
```

Lifecycle tasks such as `build`, `check` and `assemble` are entry points into the graph; the work happens in the action tasks they depend on, whose names come from the applied plugins.

## Reading task outcomes

Check each selected task's outcome before saying the work happened. `SUCCESS` means the action ran; `UP_TO_DATE` and `FROM_CACHE` mean Gradle reused a valid earlier result; `NO_SOURCE` and `SKIPPED` mean no action ran. A green lifecycle task whose action tasks are all reused or skipped doesn't show that the requested operation ran. The single-task view of `query_build(kind="TASKS", query=":app:compileKotlin")` adds the task's provenance, skip reason and captured output.

## Flags worth a second thought

| Flag | What to know |
| :--- | :--- |
| `--rerun` | Forces one task's action, ignoring up-to-date checks and the cache. Prefer it to `--rerun-tasks`; available from Gradle 7.6. |
| `--rerun-tasks` | Reruns every task in the graph, including included builds. Expensive; needing it to get a correct result points at wrong input or output tracking. |
| `--continue` | Lists every failure in one run; what it lets run after a failure is not proof that dependent work succeeds. |
| `--offline` | Uses only cached dependencies; a success says nothing about what repositories serve now. |
| `--refresh-dependencies` | Rechecks dependency metadata with the repositories; it does not rerun tasks. |
| `--build-cache` | Enables task-output reuse for this run; separate from the dependency cache and the configuration cache. |
| `--parallel` | Runs independent projects in parallel. Safe only when projects share no mutable state; pin the wrapper, JDK, toolchain and dependency versions before comparing timings. |
| `--warning-mode=all` | Shows every deprecation; use `fail` only as a deliberate migration gate. |
| `--console=plain` | Plain console text when you need it raw; the structured `query_build` views usually serve better. |

Leave `--quiet` off while collecting failure evidence, since it suppresses the output you need. Use `--` to separate Gradle's own options from positional arguments for a task that takes them (`:app:run -- --port=8080`).

When structured failure records aren't enough, add `--stacktrace` first, then `--info`; use `--debug` only for a narrow local diagnosis, because it is very noisy and can print sensitive paths and values.

Kotlin DSL accessor generation is not stored in the build cache, so missing remote cache hits for it are expected rather than a sign of misconfiguration.

Leave the daemon on for normal local and CI work. Use `--no-daemon` only for a documented environment constraint or a controlled comparison; [Troubleshooting](troubleshooting.md) covers daemon identity.

## Slow builds

Before concluding where time went, separate configuration time, task execution, dependency resolution, cache outcomes and daemon JVM behaviour; the dashboard's `Work:` counts and the TASKS outcomes give a first split.

If a build is slow and you need evidence of where the time goes, a published [Build Scan](https://develocity.ai/product/build-scan/) / [Performance Insights](https://develocity.ai/product/performance-insights/) separates configuration, task execution, and dependency resolution, and shows whether work was recomputed; use it to guide which phase to optimize rather than guessing. Develocity publishes an [llms.txt](https://develocity.ai/llms.txt) catalog and serves its product pages as Markdown when fetched with `Accept: text/markdown`.

A scan still needs the developer's explicit agreement first; see the scan rule in [SKILL.md](../SKILL.md).

## Gradle docs

- Command line: `gradle_docs(path="userguide/command_line_interface.md")`
- Tasks and graph inspection: `gradle_docs(path="userguide/task_basics.md")`
- Incremental build and the build cache: `gradle_docs(path="userguide/gradle_optimizations.md")`
