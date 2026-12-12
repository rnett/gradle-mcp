[//]: # (@formatter:off)

# Lookup Tools

Tools for looking up detailed information about past Gradle builds ran by this MCP server.

## query_build

Reads a build run through this server, running or finished, by its Build ID, instead of parsing console output.
DASHBOARD (default) shows status, active tasks and recent failures; TASKS, TESTS, FAILURES and PROBLEMS list those and show one in detail; CONSOLE reads the console.
For a failed build, PROBLEMS is where to look before reading build files.
Run builds with `gradle`.

<details>

<summary>Input schema</summary>


```json
{
  "properties": {
    "buildId": {
      "type": [
        "string",
        "null"
      ],
      "description": "The Build ID to read. Left out, recent builds are listed, whatever the `kind`."
    },
    "kind": {
      "enum": [
        "DASHBOARD",
        "CONSOLE",
        "TASKS",
        "TESTS",
        "FAILURES",
        "PROBLEMS"
      ],
      "description": "What to read. Defaults to DASHBOARD.",
      "type": "string"
    },
    "query": {
      "type": [
        "string",
        "null"
      ],
      "description": "Depends on `kind`. TASKS: a task path prefix. TESTS: a test name prefix. FAILURES and PROBLEMS: an exact ID from the list. CONSOLE: a regex; matching lines are listed with their line numbers, from the start of the log. When a TASKS, TESTS, FAILURES or PROBLEMS query matches one item, its details are shown; an exact name is shown even when longer names share it as a prefix."
    },
    "outputFile": {
      "type": [
        "string",
        "null"
      ],
      "description": "Writes the whole result, unpaged, to this path instead of returning it."
    },
    "pagination": {
      "type": "object",
      "required": [],
      "properties": {
        "offset": {
          "type": [
            "integer",
            "null"
          ],
          "minimum": -2147483648,
          "maximum": 2147483647
        },
        "limit": {
          "type": [
            "integer",
            "null"
          ],
          "minimum": -2147483648,
          "maximum": 2147483647
        }
      },
      "description": "`offset` is the zero-based first item and `limit` the number of items (default 20). For CONSOLE without a `query`, leaving `offset` out shows the last `limit` lines, and an `offset` counts lines from the first line of the log. One test, task, failure or problem shown in detail is read by lines: `offset` is its first line, and leaving `limit` out shows as many lines as fit."
    },
    "outcome": {
      "enum": [
        "SUCCESS",
        "FAILED",
        "SKIPPED",
        "UP_TO_DATE",
        "FROM_CACHE",
        "NO_SOURCE",
        "CANCELLED",
        "IN_PROGRESS"
      ],
      "description": "Only tasks or tests with this outcome, such as FAILED.",
      "type": "string"
    },
    "testIndex": {
      "type": [
        "integer",
        "null"
      ],
      "minimum": -2147483648,
      "maximum": 2147483647,
      "description": "Which run of a test to show, from zero, when it ran more than once."
    },
    "taskPath": {
      "type": [
        "string",
        "null"
      ],
      "description": "Only tests run by tasks whose path starts with this. TESTS only."
    }
  },
  "required": [],
  "type": "object"
}
```


</details>


## wait_build

Waits for a background build started with `gradle` until it prints a line matching `waitFor`, completes `waitForTask`, or, with neither, finishes; at most `timeout` seconds.
Returns the end of the console. Read the rest of the build with `query_build`.

<details>

<summary>Input schema</summary>


```json
{
  "properties": {
    "buildId": {
      "type": "string",
      "description": "The Build ID of a background build."
    },
    "timeout": {
      "type": "number",
      "minimum": -1.7976931348623157E308,
      "maximum": 1.7976931348623157E308,
      "description": "Most seconds to wait. Defaults to 600. Some clients wait less per call; call again to keep waiting."
    },
    "waitFor": {
      "type": [
        "string",
        "null"
      ],
      "description": "Returns when a console line matches this regex, such as a server's startup line."
    },
    "waitForTask": {
      "type": [
        "string",
        "null"
      ],
      "description": "Returns when the task at this path completes."
    },
    "afterCall": {
      "type": "boolean",
      "description": "Matches only console lines and tasks after this call, ignoring earlier ones."
    }
  },
  "required": [
    "buildId"
  ],
  "type": "object"
}
```


</details>




