# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Dependency report fails before Gradle 8.11** ([Dependencies](dependencies/README.md)): the report's init script reads `ProjectDependency.path`, which Gradle added in 8.11, so on Gradle 8.10 the script doesn't compile and every dependency report fails, while builds otherwise run on whatever Gradle the project uses; seen running the report on a Gradle 8.10 project, `dependencies-report.init.gradle.kts:298,399`.
- **Consumers lost under a filter** ([Dependencies](dependencies/README.md)): asking for consumers together with a `dependency` filter drops every parent the filter doesn't match, so a library's consumers lose their real parents and can name the library itself, while the consumer stories ask for one library's consumers this way; seen 2026-12-07 on this repository's `runtimeClasspath`, where `org.jetbrains:annotations` has 15 consumers without a filter and only itself with `org\.jetbrains:annotations(:.*)?`. The report's init script leaves non-matching dependencies out before the server inverts the graph (`dependencies-report.init.gradle.kts:886-895`), and the parser hangs what's left under whatever was printed above it (`GradleDependencyService.kt:331,348-352`).

