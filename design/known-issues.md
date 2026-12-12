# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Pre-release wrappers get latest stable** ([Gradle docs](gradle-docs/README.md)): a project whose wrapper is a release candidate or milestone gets the latest stable release's docs, because the wrapper version is read with a pattern that only matches plain release numbers (`GradlePathUtils.kt:73`), though Gradle publishes a docs archive for each release candidate and milestone (`gradle-9.9.0-rc-1-docs.zip`, `gradle-9.10.0-milestone-1-docs.zip`, read 2026-12-12).
