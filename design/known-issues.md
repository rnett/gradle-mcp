# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Kept report answers a build-wide filter unlike a run** ([Dependencies](dependencies/README.md)): asked across the build with only the dependency filter `com.example.kept:base:.*`, the kept report's answer starts with the root project `:` where the question's own run starts with `:lib`, so "a report across the build answers narrower questions as their own runs would" fails at `KeptDependencyReportsIntegrationTest.kt:104`; seen 2026-12-08, failing the same way on `e08ac91f`.


