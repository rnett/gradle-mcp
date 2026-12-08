# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Stale unresolved-filter assertion** ([Dependencies](dependencies/README.md)): `UnresolvedConfigurationsIntegrationTest`'s "a dependency filter that matches nothing names the configurations it couldn't search" still expects "matched zero dependencies in project ':'", while a direct-only report now says the filter "matched none of the direct dependencies" since `f34695bf`, so `./gradlew check` fails on it; `UnresolvedConfigurationsIntegrationTest.kt:110`, `dependencies-report.init.gradle.kts:765`.

