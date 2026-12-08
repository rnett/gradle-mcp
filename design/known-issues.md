# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Plugin updates checked against project repositories** ([Dependencies](dependencies/README.md)): update checks resolve every candidate, build-classpath plugins included, through a detached configuration of the project (`src/main/resources/init-scripts/dependencies-report.init.gradle.kts:1122,1178`), which as read resolves against the project's repositories rather than the build script's, so a plugin published only to the Gradle Plugin Portal would come back `[UPDATE CHECK SKIPPED]`. Inferred from the code, not run.

