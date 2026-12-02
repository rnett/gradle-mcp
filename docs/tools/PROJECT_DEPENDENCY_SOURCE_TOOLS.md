[//]: # (@formatter:off)

# Project Dependency Source Tools

Tools for searching and inspecting source code of Gradle dependencies.

## read_dependency_sources

Reads the source of the project's dependencies and plugins, the JDK and Gradle itself, which the shell can't reach.
Every call needs one scope: `projectPath`, `configurationPath`, `sourceSetPath` or `gradleOwnSource`; given several, the last in that list is used.
Plugins appear only under a `:buildscript` source set, and the JDK's sources under `jdk/sources/`.
The output starts with the absolute path of the sources root. Use `search_dependency_sources` to find what to read.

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
      "description": "Scopes the call to a Gradle project's dependencies, such as `:app`."
    },
    "configurationPath": {
      "type": [
        "string",
        "null"
      ],
      "description": "Scopes the call to one configuration's dependencies, such as `:app:debugCompileClasspath`."
    },
    "sourceSetPath": {
      "type": [
        "string",
        "null"
      ],
      "description": "Scopes the call to one source set's dependencies, such as `:app:main`. A project's plugins are under its `:buildscript` source set, such as `:buildscript` or `:app:buildscript`."
    },
    "dependency": {
      "type": [
        "string",
        "null"
      ],
      "description": "Narrows the scope to dependencies whose whole `group:name:version[:variant]` matches this regex (`group:name` for unresolved ones). `jdk` selects only the JDK's sources. Blank is ignored."
    },
    "gradleOwnSource": {
      "type": "boolean",
      "description": "Scopes the call to Gradle's own source instead of the project's dependencies."
    },
    "path": {
      "type": [
        "string",
        "null"
      ],
      "description": "What to read: a file or directory as `group/artifact/...` with no version, such as `org.jetbrains.kotlin/kotlin-stdlib/kotlin/collections/List.kt`, with the JDK's files under `jdk/sources/`; or a dotted package name, such as `kotlin.collections`, to list its sub-packages and symbols. Left out, lists the top of the sources root."
    },
    "forceDownload": {
      "type": "boolean",
      "description": "Downloads and indexes the scope's sources again. Only for corrupt or missing files; after a dependency change, use `fresh`."
    },
    "fresh": {
      "type": "boolean",
      "description": "Asks Gradle for the scope's dependencies again instead of using the last answer. Use after the project's dependencies change."
    },
    "pagination": {
      "type": [
        "object",
        "null"
      ],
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
      "description": "Which lines to show: `offset` is the zero-based first line and `limit` the number of lines, and a range needs both, since `offset` alone gives 20 lines. Left out, a file is read whole, in pages of whole lines that stop before 30,000 characters with the next offset in the output, and a directory or package listing shows 100 lines."
    }
  },
  "required": [],
  "type": "object"
}
```


</details>


## search_dependency_sources

Searches the source of the project's dependencies and plugins, the JDK and Gradle itself, which the shell can't reach.
Every call needs one scope: `projectPath`, `configurationPath`, `sourceSetPath` or `gradleOwnSource`; given several, the last in that list is used.
Plugins appear only under a `:buildscript` source set, and the JDK's sources under `jdk/sources/`.
There are three modes: full-text search of file contents (the default), declaration search by name, and glob search of file paths.
Matches within 2 lines of each other in a file come back as one result.
Read what it finds with `read_dependency_sources`.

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
      "description": "Scopes the call to a Gradle project's dependencies, such as `:app`."
    },
    "configurationPath": {
      "type": [
        "string",
        "null"
      ],
      "description": "Scopes the call to one configuration's dependencies, such as `:app:debugCompileClasspath`."
    },
    "sourceSetPath": {
      "type": [
        "string",
        "null"
      ],
      "description": "Scopes the call to one source set's dependencies, such as `:app:main`. A project's plugins are under its `:buildscript` source set, such as `:buildscript` or `:app:buildscript`."
    },
    "dependency": {
      "type": [
        "string",
        "null"
      ],
      "description": "Narrows the scope to dependencies whose whole `group:name:version[:variant]` matches this regex (`group:name` for unresolved ones). `jdk` selects only the JDK's sources. Blank is ignored."
    },
    "gradleOwnSource": {
      "type": "boolean",
      "description": "Scopes the call to Gradle's own source instead of the project's dependencies."
    },
    "query": {
      "type": "string",
      "description": "What to search for, in the syntax of `searchType`. FULL_TEXT: a Lucene query, case-insensitive; escape Lucene's special characters, such as `:`, `=` and `+`, with `\\`. DECLARATION: case-sensitive. A bare name matches simple and fully qualified names; `name:Foo` matches simple names only; `fqn:com.example.Foo` matches fully qualified names literally, dots and case included. Both fields take `*` and `?` wildcards, as in `fqn:*.Foo` or `fqn:com.example.*`, and `/regex/` matches fully qualified names by regex. GLOB: a glob over file paths, such as `**/AndroidManifest.xml`, which ignores case only on Windows; a query with none of `*?[]{}\\` is a case-insensitive substring of the path."
    },
    "searchType": {
      "enum": [
        "DECLARATION",
        "FULL_TEXT",
        "GLOB"
      ],
      "description": "FULL_TEXT (default) searches file contents, DECLARATION searches the names of classes, functions and other declarations, and GLOB searches file paths. Each mode's syntax is under `query`.",
      "type": "string"
    },
    "forceDownload": {
      "type": "boolean",
      "description": "Downloads and indexes the scope's sources again. Only for corrupt or missing files; after a dependency change, use `fresh`."
    },
    "fresh": {
      "type": "boolean",
      "description": "Asks Gradle for the scope's dependencies again instead of using the last answer. Use after the project's dependencies change."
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
    }
  },
  "required": [
    "query"
  ],
  "type": "object"
}
```


</details>




