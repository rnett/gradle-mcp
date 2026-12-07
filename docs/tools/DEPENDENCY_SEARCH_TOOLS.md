[//]: # (@formatter:off)

# Dependency Search Tools

Tools for querying maven repositories for dependency information.

## lookup_maven_versions

Lists the released versions of a Maven library, newest first with publish dates, from deps.dev's index of Maven Central, so a version is checked rather than guessed.
A version deps.dev hasn't dated yet, usually a release from the last week or so, is listed first.
`inspect_dependencies` shows whether and at which version the project already uses it.

<details>

<summary>Input schema</summary>


```json
{
  "properties": {
    "coordinates": {
      "type": "string",
      "description": "The library as `group:artifact`, such as `org.jetbrains.kotlinx:kotlinx-coroutines-core`."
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
      "description": "`offset` is the zero-based first version and `limit` the number of versions (default 5)."
    }
  },
  "required": [
    "coordinates"
  ],
  "type": "object"
}
```


</details>




