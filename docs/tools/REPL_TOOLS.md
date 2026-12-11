[//]: # (@formatter:off)

# REPL Tools

Tools for interacting with a Kotlin REPL session.

## kotlin_repl

Runs Kotlin snippets against one source set's classes and dependencies in a separate JVM, to see what code actually does: call a function on real input, probe state, try an API or render Compose UI.
To learn an API's shape or signature, read its source with `search_dependency_sources` or `read_dependency_sources` instead; that needs no JVM.
Each session is known by the ID `start` returns, so agents sharing the server each keep their own. A session runs one snippet at a time, so snippets side by side need a second session. A session idle for 15 minutes ends, and `start` with its ID brings it back.
When the client would end a `start` before the session's Gradle build finishes, the build carries on in the background and the call returns its Build ID, to wait on with `wait_build` before calling `start` again.

<details>

<summary>Input schema</summary>


```json
{
  "properties": {
    "command": {
      "enum": [
        "start",
        "stop",
        "run"
      ],
      "description": "`start` begins a session on `projectPath` and `sourceSet` and returns its ID; given a `sessionId`, it replaces that session under the same ID, which picks up changed project sources. `run` executes `code` in the session, whose variables, functions and imports persist from runs that succeed. `stop` ends the session and frees its JVM.",
      "type": "string"
    },
    "sessionId": {
      "type": [
        "string",
        "null"
      ],
      "description": "The ID `start` returned. Required for `run` and `stop`; leave it out of `start` to begin a new session. Only IDs the server returned are accepted."
    },
    "projectRoot": {
      "type": "string",
      "description": "Absolute path to the Gradle project root, the directory holding settings.gradle(.kts) and gradlew. Left out, `GRADLE_MCP_PROJECT_ROOT` is used; a value given here wins over it."
    },
    "projectPath": {
      "type": [
        "string",
        "null"
      ],
      "description": "Gradle project path, such as `:app`. Required for `start`."
    },
    "sourceSet": {
      "type": [
        "string",
        "null"
      ],
      "description": "A JVM source set, such as `main`, `test` or `jvmTest`. Required for `start`."
    },
    "additionalDependencies": {
      "type": "array",
      "items": {
        "type": "string"
      },
      "description": "Maven coordinates (`group:artifact:version`) added to the session's classpath."
    },
    "env": {
      "type": "object",
      "additionalProperties": {
        "type": "string"
      },
      "description": "Environment variables for the session's JVM, added to those from `envSource`."
    },
    "envSource": {
      "enum": [
        "NONE",
        "INHERIT",
        "SHELL"
      ],
      "description": "Where the session's JVM gets its base environment variables. Defaults to `INHERIT`.",
      "type": "string"
    },
    "optIn": {
      "type": "array",
      "items": {
        "type": "string"
      },
      "description": "Annotations to opt in to, such as `kotlinx.coroutines.ExperimentalCoroutinesApi`."
    },
    "code": {
      "type": [
        "string",
        "null"
      ],
      "description": "The Kotlin snippet to execute. Required for `run`. It compiles with the project's compiler plugins but not its annotation processors (KSP, kapt or Java), so a class it declares gets no generated code; put such a class, like a Room entity, a Dagger component or a Moshi `@JsonClass`, in the project's sources and call `start` with the session's ID to pick it up."
    },
    "valueClassFix": {
      "type": "boolean",
      "description": "From Kotlin 2.3.20, a snippet can't use anything an earlier snippet declared with a value class in its signature, such as a function taking Compose's `Color` or `Dp`, or a `val` holding a `Duration`: it fails with `NoSuchMethodError` on a mangled name. `start` works around it by default with a small compiler plugin, which on Kotlin 2.2 also stops Compose's compiler crashing on a call to a constructor an earlier snippet declared. Set to `false` if `start` reports `ValueClassFixRegistrar` failing to load, or snippets fail inside `ValueClassFixIrExtension`."
    }
  },
  "required": [
    "command"
  ],
  "type": "object"
}
```


</details>




