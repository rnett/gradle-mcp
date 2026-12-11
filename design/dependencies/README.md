# Dependencies

The resolved dependency graph as Gradle sees it, so an agent can answer "which version is on the classpath and why", "who pulls this in", and "what can I upgrade" without reading build files, which miss transitive and dynamic versions. The tools are `inspect_dependencies` and `lookup_maven_versions`.

## Who uses it

Agents use it on the developer's behalf, at four kinds of moment:

- **A classpath surprise mid-task.** A `NoSuchMethodError`, a test classpath that differs from main, a plugin dragging in an old library. One library in one configuration, answered quickly so the fix can follow.
- **Before adding a library.** The newest release, and whether the project already has it, in a call or two.
- **Upgrades.** A pass over every declared dependency and plugin when the developer asks for one, often before a release; moving one library to a new major version; or forcing a fixed version of a vulnerable library the project gets transitively. A pass is occasional, needs the network and can take a while, and its result is a list the agent works through; each upgrade ends with the agent checking which version now wins everywhere it's used.
- **Planning a change to the graph.** Who would be affected by dropping or moving a dependency, traced edge by edge across the build.

The developer asks for these, reviews the edits the agent makes from them, and owns what update checks go through: the repositories the build declares, their credentials and any proxy.

## User requirements

- An agent can find out which version of a library a project's configuration actually uses, transitive dependencies and plugins included, without reading build files.
- An agent can see why that version won: it was the one asked for, it won a conflict, or a constraint or platform chose it.
- An agent can see what pulls a dependency in directly, and follow those links back to the declaration that brings it.
- An agent can check whether the project already has a library, at any depth, before adding it.
- An agent can list in one call every declared dependency and plugin across the build that has a newer release, with its current and newest version and where it's used, and can limit that to stable releases or to versions matching a pattern.
- An agent can tell which dependencies couldn't be checked for updates, so a missing update is never read as "up to date".
- An agent can confirm that a version of a library or plugin has been released, and when, before writing it into a build, for anything published to Maven Central, Google's Maven repository or the Gradle Plugin Portal.

## Non-functional requirements

- **Exactly what Gradle resolved.** Versions, reasons and links are Gradle's own resolution of that configuration on this machine, in a run made since the build files last changed, never inferred from build files.
- **Current, without running the same build twice.** Every answer reflects the build files as they stand, even straight after an edit. A slightly different question about a build Gradle has already resolved, such as the same report narrowed another way or with consumers, shouldn't need Gradle to run again, and when Gradle does run, configuring the build should stay short.
- **The network only when asked.** A report needs only what resolving the build already needs, so it works offline or behind a proxy wherever the build does. Update checks and version lookups go out to the network, and only when the agent asks for them.
- **Release data is current.** An update check asks the repositories at the time of the call rather than trusting a cached answer, and the later pages of its answer come from that same check. A version lookup sees a release once deps.dev has it, which for a widely used library is usually within the hour ([research](../research/deps-dev.md)).

## What it does

`inspect_dependencies` runs a dependency report on one project, or, when no project is named, on every project of the build in one Gradle run, and can narrow it to one configuration or source set. It shows each configuration's direct dependencies, or the full tree with the transitive ones when the agent asks for it, each with the version Gradle selected, why (a conflict, a constraint, the requested version), whether it's direct, and the configuration it came from. Plugins on the build classpath are included by default under `buildscript:` configurations and can be left out. Configurations Kotlin Multiplatform uses internally are hidden.

The agent narrows the report with a regex over coordinates (`group:name:version[:variant]`) or a regex over versions. A filter searches what the report shows, so finding a library the project gets transitively takes the full tree; a narrowed full tree keeps the dependencies a match sits under, so each match keeps its place and its consumers. Asking for consumers adds, to each dependency, the dependencies that directly depend on it; that needs the full graph, so it always shows the full tree. Results are paged by project, and a page stays under 10 KB; a project too large for a page on its own is cut there, with a note saying how to narrow the report.

Update checks are opt-in, because they go to the project's repositories over the network, and for plugins to the build script's, which include the plugin repositories. With them on, each dependency shows the latest version available. Stable releases can be required, which leaves out pre-releases (alphas, betas, milestones, release candidates, previews, snapshots, dev and early-access builds) and nothing else, and never offers a release older than the one in use, even when that one is a pre-release. Asking for updates only gives a flat list, one line per dependency that can move, with its current and latest version and the projects and source sets that use it, and one per dependency whose check failed, marked as skipped. A dependency is marked `[UPDATE CHECK SKIPPED]` only when it was checked and the check genuinely failed. When checks fail, both views say why above the dependencies, on every page: Gradle's reason once for each distinct cause rather than once per dependency, so credentials a repository turns down read as one reason, and a repository that's down or behind a blocking proxy as one or two: its error, and Gradle's note if it disabled the repository. If the report build is cancelled, the call fails rather than returning a partial graph. In a client that ends long calls on its own, a report still running shortly before that point returns its run's Build ID and leaves it running; the agent waits for it with `wait_build` and asks again, which Gradle's caches usually make quick. A report that hands off again, as an update check across a large build can, since it asks the repositories every time, is narrowed by project, configuration, source set or dependency filter, which the message says. A configuration Gradle can't resolve as a whole doesn't fail the call: it's listed with Gradle's reason in place of its dependencies, the rest of the report carries on, and the updates-only list and a filter that matches nothing name it too.

Gradle runs only when an answer needs it. The server keeps the reports Gradle made while the build's files stay as they were, and answers a later question from one that already holds the answer: its next page, the same report narrowed further by project, configuration, source set, dependency or version, cut to direct dependencies, or with consumers when it holds the full tree. A question that needs more than any kept report printed, such as consumers after a direct-only report, runs Gradle. A report made with an update check also answers later questions that don't ask for one, but a new question that asks for update checks always runs Gradle and asks the repositories again; only the later pages of its answer come from the same check. The build's files are its settings and build scripts, properties files, version catalogs and lock files, the rest of the root `gradle` folder, everything in `buildSrc` and in builds included from inside the project, and the Gradle user home's properties and init scripts. When one of them changes, or one is added or removed, the next question runs Gradle. An answer from a kept report says how old the report is, and `fresh` runs Gradle regardless and has it ask the repositories again, for what the server can't see: an environment variable or another file the build reads, an included build outside the project, or a new snapshot or dynamic version in a repository.

`lookup_maven_versions` lists the released versions of a `group:artifact` from deps.dev, which covers Maven Central, Google's Maven repository and the Gradle Plugin Portal, with a plugin looked up by its marker artifact. Versions come newest first with publish dates, five at a time by default. A version deps.dev hasn't dated yet, which for Maven Central is usually a release from the last week, is listed first and marked as undated. Agents use it to confirm a version exists before writing it into a build. When deps.dev has no library by that name the call says so, reminding the agent that names are case-sensitive and which repositories deps.dev covers, and when deps.dev can't be reached or answers with an error the call fails with the reason, so neither reads as a library with no releases.

## Not this

- No edits. Changing declarations is the agent's job, guided by the [skills](../skills/README.md).
- No keyword search for libraries on Maven Central. There's no public API that covers it reliably.
- No transitive consumer queries. The blast radius of a change is worked out by walking the direct consumer edges.
- `latestVersion` never explains why a version was selected; it is only what an update check found.
- Not the projects of included builds. A report covers the projects of the build itself, not those of the builds it includes.

## Where it's heading

Nothing recorded beyond the product's direction and the [roadmap](../roadmap.md). Giving each dependency in a source view a file of its dependencies and consumers is under [dependency sources](../dependency-sources/README.md).

## Notes

- Progress for a source download during a dependency report counts configurations, twice each, not artifacts, and shows no line per artifact.
