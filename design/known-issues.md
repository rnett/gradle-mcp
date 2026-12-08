# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Updates-only hides failed checks** ([Dependencies](dependencies/README.md)): asking for updates only lists just the dependencies that have a newer version, so one whose update check failed is left out and reads as up to date, while the upgrade pass story has the agent see the skipped ones in that list and the feature's requirements say a missing update is never read as "up to date"; `GradleDependencyTools.kt:271`.
- **Dependency report fails before Gradle 8.11** ([Dependencies](dependencies/README.md)): the report's init script reads `ProjectDependency.path`, which Gradle added in 8.11, so on Gradle 8.10 the script doesn't compile and every dependency report fails, while builds otherwise run on whatever Gradle the project uses; seen running the report on a Gradle 8.10 project, `dependencies-report.init.gradle.kts:298,399`.

