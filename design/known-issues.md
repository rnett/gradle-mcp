# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Implicit parallel model building** ([Builds](builds/README.md)): the server fetches a Tooling API model without setting `org.gradle.tooling.parallel` (`src/main/kotlin/dev/rnett/gradle/mcp/gradle/GradleProvider.kt:278-279`), which Gradle 9.8 deprecates for projects with `org.gradle.parallel` on and makes an error in Gradle 10, so those builds may show a deprecation the developer didn't cause; not tried ([9.x upgrading guide](https://docs.gradle.org/9.9.4/userguide/upgrading_version_9.html#deprecate_implicit_parallel_model_building)).
- **jbang on Windows in Claude Code** ([Server](server/README.md)): the docs' `"command": "jbang"` may not start in Claude Code on Windows, where `jbang` is a `.cmd` and reports of a bare `npx` failing with `spawn ENOENT` reach 2.1.156; not tried ([research](research/mcp-clients.md), [#58510](https://github.com/anthropics/claude-code/issues/58510)).
