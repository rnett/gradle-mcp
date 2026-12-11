[//]: # (@formatter:off)

# Execution Tools

Tools for executing Gradle tasks and running tests.

## gradle

Runs a Gradle command line in the project, in place of `./gradlew`.
A build runs in the foreground by default, reporting progress and ending with a summary that leads with its Build ID; `background` is for servers, parallel work and long builds.
A foreground build stops if its call is cancelled, which some clients do on their own after a minute or a few, so run a build that may take longer in the background.
When the client would end the call before the build finishes, the build carries on in the background and the call returns its Build ID.
With the Build ID, `query_build` reads the build's tasks, tests, failures, problems and console, and `wait_build` waits on a background build.
Prefer `--rerun`, which reruns the task it follows, to `--rerun-tasks`, which reruns every task, included builds too.
To read Gradle's own source, use `read_dependency_sources` or `search_dependency_sources` with `gradleOwnSource`.

<details>

<summary>Input schema</summary>


```json
{
  "properties": {
    "projectRoot": {
      "type": "string",
      "description": "Absolute path to the Gradle project root, the directory holding settings.gradle(.kts) and gradlew. Left out, `GRADLE_MCP_PROJECT_ROOT` is used; a value given here wins over it."
    },
    "commandLine": {
      "type": [
        "array",
        "null"
      ],
      "items": {
        "type": "string"
      },
      "description": "The Gradle command line, as arguments: `:task` runs it in the root project, `task` in every project, `:app:task` in `:app`. Required unless stopping a build."
    },
    "background": {
      "type": "boolean",
      "description": "Returns the Build ID at once and runs the build in the background, for servers, parallel work and long builds."
    },
    "stopBuildId": {
      "type": [
        "string",
        "null"
      ],
      "description": "Stops the running background build with this Build ID; every other argument is ignored."
    },
    "captureTaskOutput": {
      "type": [
        "string",
        "null"
      ],
      "description": "Returns one task's own output, by task path, instead of the build summary. Test results come from `query_build` with kind `TESTS`."
    },
    "invocationArguments": {
      "type": "object",
      "required": [],
      "properties": {
        "additionalEnvVars": {
          "type": "object",
          "additionalProperties": {
            "type": "string"
          },
          "description": "Environment variables to add to the Gradle process's environment."
        },
        "additionalSystemProps": {
          "type": "object",
          "additionalProperties": {
            "type": "string"
          },
          "description": "System properties to set for the Gradle process. None are inherited from the server."
        },
        "additionalJvmArgs": {
          "type": "array",
          "items": {
            "type": "string"
          },
          "description": "JVM arguments for the Gradle process."
        },
        "additionalArguments": {
          "type": "array",
          "items": {
            "type": "string"
          },
          "description": "Arguments added to the Gradle command line."
        },
        "publishScan": {
          "type": "boolean",
          "description": "Publishes a build scan (`--scan`) and returns its URL. Use only with the developer's agreement: the server accepts Gradle's terms of service for them, and the build's data leaves the machine, to scans.gradle.com or to the company's own Develocity server when the build configures one."
        },
        "envSource": {
          "enum": [
            "NONE",
            "INHERIT",
            "SHELL"
          ],
          "description": "Where the build's environment variables come from: INHERIT (default) takes the server's, SHELL starts a shell and reads its variables, and NONE starts empty. Use SHELL when variables such as JDK paths are missing, which happens when the server started before the shell's environment was loaded.",
          "type": "string"
        },
        "javaHome": {
          "type": [
            "string",
            "null"
          ],
          "description": "The path to the Java home directory to use for the Gradle daemon. When provided, it takes precedence over the project's daemon JVM settings (gradle/gradle-daemon-jvm.properties and org.gradle.java.home) and over JAVA_HOME from the environment, even if those settings contain invalid values. A path that is not an existing directory fails the call. When omitted, the project's daemon JVM settings take precedence, then JAVA_HOME from the environment (see envSource), then the Tooling API default."
        }
      },
      "description": "Additional advanced invocation arguments for the Gradle process."
    }
  },
  "required": [],
  "type": "object"
}
```


</details>




