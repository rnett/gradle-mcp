# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Undated versions dropped** ([Dependencies](dependencies/README.md)): `lookup_maven_versions` silently leaves out any version deps.dev gives without a publish date (`src/main/kotlin/dev/rnett/gradle/mcp/maven/DepsDevService.kt:43`), and deps.dev's maintainers said Maven Central dates can lag a new release, so the newest release could be missing, or a new library read as having none. None were undated in more than 50 packages read on 2026-12-07 ([research](research/deps-dev.md)).

