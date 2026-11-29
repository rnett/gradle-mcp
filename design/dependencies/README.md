# Dependencies

The resolved dependency graph as Gradle sees it, so an agent can answer "which version is on the classpath and why", "who pulls this in", and "what can I upgrade" without reading build files, which miss transitive and dynamic versions. The tools are `inspect_dependencies` and `lookup_maven_versions`.

## What it does

`inspect_dependencies` runs a dependency report on a project, or narrows it to one configuration or source set. It shows each dependency with the version Gradle selected, why (a conflict, a constraint, the requested version), whether it's direct, and the configuration it came from. Plugins on the build classpath are included by default under `buildscript:` configurations and can be left out. Configurations Kotlin Multiplatform uses internally are hidden.

The agent narrows the report with a regex over coordinates (`group:name:version[:variant]`), a regex over versions, or direct dependencies only. Asking for consumers adds, to each dependency, the dependencies that directly depend on it; that needs the full graph, so it overrides a request for direct dependencies only, and says so. Results are paged by project.

Update checks are opt-in, because they go to the project's repositories over the network. With them on, each dependency shows the latest version available, and stable versions can be required. Asking for updates only gives a flat list, one line per dependency that can move, with its current and latest version and the projects and source sets that use it. A dependency is marked `[UPDATE CHECK SKIPPED]` only when it was checked and the check genuinely failed. If the report build is cancelled, the call fails rather than returning a partial graph.

`lookup_maven_versions` lists the released versions of a `group:artifact` from deps.dev, newest first with publish dates, five at a time by default. Agents use it to confirm a version exists before writing it into a build.

## Not this

- No edits. Changing declarations is the agent's job, guided by the [skills](../skills/README.md).
- No keyword search for libraries on Maven Central. There's no public API that covers it reliably.
- No transitive consumer queries. The blast radius of a change is worked out by walking the direct consumer edges.
- `latestVersion` never explains why a version was selected; it is only what an update check found.

## Where it's heading

Nothing recorded beyond the product's direction. Giving each dependency in a source view a file of its dependencies and consumers is under [dependency sources](../dependency-sources/README.md).

## Notes

- Progress for a source download during a dependency report counts configurations, twice each, not artifacts, and shows no line per artifact.
- `lookup_maven_versions` turns any failure, network errors included, into "no versions found".
