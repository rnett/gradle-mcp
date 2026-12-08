# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Version note says was null** ([Dependencies](dependencies/README.md)): in the full report, a classpath dependency declared in a configuration that only declares dependencies, such as `implementation`, reads `(was null in implementation)`, because the declaring configuration's entry has no version and the note is added whenever the two versions differ (`GradleDependencyTools.kt:182-186`); seen in the full report of `UpdateCheckFailuresIntegrationTest`'s project.
- **Version filter drops unchecked dependencies** ([Dependencies](dependencies/README.md)): with a version filter, the server matches a dependency whose update check failed on its current version, having no latest one (`DependencyFilterMatcher.kt:28`), so one whose current version doesn't match the filter is dropped from the report, `[UPDATE CHECK SKIPPED]` mark and all, though the requirement says an agent can tell which dependencies couldn't be checked.
- **Dependency pages counted, not sized** ([Dependencies](dependencies/README.md)): `inspect_dependencies` pages 20 projects or 20 update entries at a time whatever their length (`Pagination.kt:71-104`, `GradleDependencyTools.kt:123,243`), with no character limit, so a page of large projects' trees can pass the 30,000 characters the product's requirement on results arriving whole relies on.

