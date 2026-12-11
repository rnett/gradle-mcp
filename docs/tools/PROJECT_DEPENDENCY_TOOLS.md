[//]: # (@formatter:off)

# Project Dependency Tools

Tools for querying Gradle dependencies and checking for updates.

## inspect_dependencies

Shows the project's resolved dependencies, plugins and the versions Gradle actually selected, which reading build files misses. It shows each configuration's direct dependencies unless the full tree is asked for with `onlyDirect` false. It can also check for newer versions and show what depends on each dependency.
While the build's files are unchanged, a question an earlier report already holds the answer to is answered from that report, and says so.
When the client would end the call before the report's Gradle run finishes, the run carries on in the background and the call returns its Build ID, to wait on with `wait_build` before asking again.
`lookup_maven_versions` lists a library's released versions, and running `dependencyInsight` with `gradle` explains why a version was selected.

<details>

<summary>Input schema</summary>


```json
{
  "properties": {
    "projectRoot": {
      "type": "string",
      "description": "Absolute path to the Gradle project root, the directory holding settings.gradle(.kts) and gradlew. Left out, `GRADLE_MCP_PROJECT_ROOT` is used; a value given here wins over it."
    },
    "projectPath": {
      "type": [
        "string",
        "null"
      ],
      "description": "Reports only this Gradle project, such as `:app`, or `:` for the root project. Left out, the report covers every project of the build in one Gradle run; naming one is quicker on a large build."
    },
    "configuration": {
      "type": [
        "string",
        "null"
      ],
      "description": "Reports only this configuration, such as `runtimeClasspath`."
    },
    "sourceSet": {
      "type": [
        "string",
        "null"
      ],
      "description": "Reports only this source set's configurations, such as `test`. `buildscript` reports the project's plugins."
    },
    "dependency": {
      "type": [
        "string",
        "null"
      ],
      "description": "Narrows the report and the update check to dependencies matching this regex over the whole of `group:name:version[:variant]`; unresolved dependencies match as `group:name` and project dependencies as `project::path`. Blank is ignored."
    },
    "checkUpdates": {
      "type": "boolean",
      "description": "Checks the project's repositories, and the build script's for plugins, for newer versions, which needs the network, and marks each dependency that has one with `[UPDATE AVAILABLE: <version>]`. `[UPDATE CHECK SKIPPED]` marks one whose check failed, and Gradle's reasons for failed checks are listed above the dependencies, once per cause."
    },
    "onlyDirect": {
      "type": "boolean",
      "description": "Shows only direct dependencies, and checks only them for updates. Set to false for the full tree."
    },
    "includeConsumers": {
      "type": "boolean",
      "description": "Adds, for each dependency, what depends on it directly. Processes the full graph, overriding `onlyDirect`."
    },
    "updatesOnly": {
      "type": "boolean",
      "description": "Returns only the dependencies that have updates, as `group:artifact: current → latest` with the projects that use each, and those whose check failed, marked `[UPDATE CHECK SKIPPED]`, with Gradle's reasons for them listed above the dependencies. Turns on `checkUpdates`."
    },
    "stableOnly": {
      "type": "boolean",
      "description": "Ignores pre-release versions, such as alpha, beta and rc, when checking for updates."
    },
    "versionFilter": {
      "type": [
        "string",
        "null"
      ],
      "description": "Considers only update versions matching this regex, such as `1\\..*` for versions starting with 1."
    },
    "pagination": {
      "type": "object",
      "required": [],
      "properties": {
        "offset": {
          "type": "integer",
          "minimum": -2147483648,
          "maximum": 2147483647
        },
        "limit": {
          "type": "integer",
          "minimum": -2147483648,
          "maximum": 2147483647
        }
      },
      "description": "Pagination. offset = zero-based start index (default 0); limit = max items/lines to return."
    },
    "excludeBuildscript": {
      "type": "boolean",
      "description": "Leaves the project's plugins out of the report."
    },
    "fresh": {
      "type": "boolean",
      "description": "Runs Gradle even when an earlier report could answer, and has it ask the repositories again, which is slower and needs the network. For a change outside the build's files, such as an environment variable, another file the build reads, an included build outside the project, or a new snapshot in a repository."
    }
  },
  "required": [],
  "type": "object"
}
```


</details>




