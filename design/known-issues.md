# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Gradle sources zip left in temp** ([Dependency sources](dependency-sources/README.md)): a Gradle source download that fails or is cancelled partway leaves its zip in the system temp directory, since the zip is deleted only on a bad HTTP status or after extraction, `src/main/kotlin/dev/rnett/gradle/mcp/dependencies/GradleSourceService.kt:107-112,150-174`.
