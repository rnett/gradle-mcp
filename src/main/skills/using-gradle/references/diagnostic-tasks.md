# Diagnostic Tasks

Gradle's reporting tasks inspect the build without changing it. Run them through the `gradle` tool and read a report's text with `captureTaskOutput` set to the task's path, or from the single-task view of `query_build(kind="TASKS")`.

## Which task answers which question

| Question | Task |
| :--- | :--- |
| Which projects and included builds exist? | `projects` |
| Which tasks can run? | `tasks` (add `--all` for tasks without a group) |
| What does a task do, and which options does it take? | `help --task <path>` |
| What value does a project property have? | `properties`, or `properties --property <name>` for one |
| What is the resolved tree of one configuration? | `dependencies --configuration <name>` |
| Why was this version selected? | `dependencyInsight --dependency <group:name> --configuration <name>` |
| What is on the build script classpath? | `buildEnvironment` |
| Which variants does a project publish, with which attributes? | `outgoingVariants` |
| Which configurations can be resolved, and what are they for? | `resolvableConfigurations` |
| Which JDKs does Gradle see, and which would a toolchain pick? | `javaToolchains` |
| Which project or plugin owns a task? | `projects`, then `:<project>:tasks --all`, then `help --task <path>`; the TASKS view of a build that ran it shows its provenance |

For JDK and daemon questions, compare `javaToolchains`, `buildEnvironment` and `--version`: the IDE, the command line, the daemon and the toolchain can each be on a different JDK.

## Reports that plugins add

Plugins add their own reporting tasks, and their names change between plugin versions. Run `tasks --all` once to see what this build actually has, and `help --task <name>` to confirm one before invoking it:

```json
{"commandLine":["tasks","--all"]}
{"commandLine":["help","--task","<name>"]}
```

For artifacts from third-party packaging plugins (Shadow, publishing or BuildConfig plugins, for example), check what the plugin actually produced rather than what its DSL suggests: `outgoingVariants` and `resolvableConfigurations` show the component model, and `publishToMavenLocal` writes the POM, Gradle Module Metadata and artifact names you can read as evidence.

## Gradle docs

- Viewing and debugging dependencies: `gradle_docs(path="userguide/viewing_debugging_dependencies.md")`
- Toolchains: `gradle_docs(path="userguide/toolchains.md")`
