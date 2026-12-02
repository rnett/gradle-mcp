[//]: # (@formatter:off)

# Gradle Docs Tools

Tools for querying and reading Gradle documentation.

## gradle_docs

Searches and reads the official Gradle documentation (user guide, DSL reference, release notes, best practices, upgrade guides, javadoc and samples) for the project's own Gradle version, instead of a web search that finds other versions' docs.
With no arguments it lists the sections and their tags. Search with `query`, then read a result's `path`.

<details>

<summary>Input schema</summary>


```json
{
  "properties": {
    "query": {
      "type": [
        "string",
        "null"
      ],
      "description": "Search terms. `tag:<tag> <term>` searches one section: `userguide` (concepts), `dsl` (build script properties and methods), `release-notes`, `best-practices`, `upgrading` (migration between versions), `javadoc` (API) or `samples`."
    },
    "path": {
      "type": [
        "string",
        "null"
      ],
      "description": "A page to read, as a path from search results, such as `userguide/command_line_interface.md`; end it with `#fragment` to read one section. `.` lists the page tree. Used over `query`."
    },
    "version": {
      "type": [
        "string",
        "null"
      ],
      "description": "The Gradle version whose docs to use. Left out, the wrapper version is read from `projectRoot` or `GRADLE_MCP_PROJECT_ROOT`, and otherwise the latest stable release is used."
    },
    "projectRoot": {
      "type": [
        "string",
        "null"
      ],
      "description": "The project whose wrapper version picks the docs when `version` is left out. Defaults to `GRADLE_MCP_PROJECT_ROOT`."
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
      "description": "Which lines of a page, or which search results, to show: `offset` is the zero-based first one and `limit` the count, and a range needs both, since `offset` alone gives 20. Left out, a page is read whole, in pages of whole lines that stop before 30,000 characters with the next offset in the output, and a search shows 20 results."
    }
  },
  "required": [],
  "type": "object"
}
```


</details>




