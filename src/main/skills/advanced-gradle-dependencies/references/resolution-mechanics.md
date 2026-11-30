# Resolution Mechanics

How the resolution engine behaves underneath the levers in the other references: caching and freshness, consistency, resolution cost, the graph and artifact phases, and where metadata comes from. Read it when the question is why resolution behaves as it does.

## Contents

- [Dependency Types and Notations](#dependency-types-and-notations)
- [Caching and Freshness](#caching-and-freshness)
- [Resolution Consistency](#resolution-consistency)
- [Resolution Cost](#resolution-cost)
- [Graph Phase and Artifact Phase](#graph-phase-and-artifact-phase)
- [Metadata Formats and Sources](#metadata-formats-and-sources)
- [More info](#more-info)

## Dependency Types and Notations

Version, variant and capability machinery applies only to module dependencies (published coordinates resolved from a repository). A project dependency resolves by variant-aware matching against the producer's consumable configurations and never touches a repository. A file dependency has no metadata, transitives or variants; declare its producing task with `builtBy(...)`, and prefer `files(...)` over `fileTree(...)`, whose order isn't stable and hurts cacheability. A version rule aimed at a file or project dependency means the model is wrong.

Notations that change resolution:

- `"g:a:1.0:classifier@zip"` or `"g:a:1.0@aar"` resolves exactly that artifact file, bypassing metadata, variant, capability and transitive handling, and works only for module dependencies. Pair it with `metadataSources { artifact() }` for repositories that serve bare files.
- `because("...")` on a dependency or constraint appears in `dependencyInsight`'s "Was requested" reason.
- The map notation (`group: 'g', name: 'a', version: '1'`) is deprecated and fails in Gradle 10; `--warning-mode=fail` surfaces it early.

`gradleApi()`, `gradleTestKit()` and `localGroovy()` resolve from the running Gradle distribution, not from repositories, so they can't be versioned, forced or substituted like modules.

## Caching and Freshness

The dependency cache under `GRADLE_USER_HOME` holds a per-repository metadata cache (resolved dynamic versions, descriptors, artifact pointers and recorded absences, each with a timestamp) and an artifact store keyed by checksum, so repositories serving the same coordinates don't overwrite each other.

- Fixed versions are cached as immutable and not rechecked.
- Dynamic versions (`1.+`, `latest.release`) and changing modules (`-SNAPSHOT`, or modules marked changing) are rechecked after a TTL, 24 hours by default.
- Artifacts stick to the repository that first supplied them: a module isn't silently re-resolved from another repository, and the build fails if it goes missing there.

TTLs are build settings: `resolutionStrategy.cacheDynamicVersionsFor(...)` and `resolutionStrategy.cacheChangingModulesFor(...)`. The command-line overrides, `--refresh-dependencies` (recheck metadata now) and `--offline` (cache only), belong to `using-gradle`. Note that `--refresh-dependencies` neither reruns tasks nor makes a changing module reproducible; the dependency cache, the task cache and the configuration cache are separate, and clearing the wrong one doesn't fix the symptom.

For ephemeral CI machines, copy or share `$GRADLE_USER_HOME/caches/modules-<version>` without the `*.lock` and `gc.properties` files, or point builds at a shared read-only cache, keeping producing and consuming Gradle versions compatible.

## Resolution Consistency

A resolved graph depends on time, repositories and cache state. Locking pins the answer ([Dependency Locking Deep Dive](dependency-locking-deep-dive.md)), repository policy and filters make provenance deterministic ([Repository Governance](repository-governance.md)), and exact declarations remove the dependence on repository metadata. A direct declaration still isn't necessarily the selected version, so confirm consistency from the resolved graph rather than from declarations.

### Consistent Resolution Across Configurations

Each resolvable configuration computes its own graph, so `compileClasspath` and `runtimeClasspath` can pick different versions of the same module when extra runtime transitives raise it. To keep them aligned:

- `runtimeClasspath.shouldResolveConsistentlyWith(compileClasspath)` makes the build fail instead of drifting when versions can't be reconciled.
- For Java projects, `java { consistentResolution { useCompileClasspathVersions() } }` applies this across source sets (incubating).

Locking pins versions over time; consistent resolution keeps one version across configurations. They combine, but they answer different problems.

## Resolution Cost

The fast path is not resolving. Resolve configurations only through task inputs or at execution time; resolving or iterating one during configuration realizes values early, breaks laziness, the configuration cache and project isolation, and is a common reason a build resolves more than it should. When resolution is slow, measure which configurations resolve and when before changing anything.

## Graph Phase and Artifact Phase

Resolution runs in two phases. The graph phase picks versions and one variant per component; the artifact phase maps each selected variant to files. Debug a wrong winner in the graph phase and a missing or extra file in the artifact phase.

### Graph Phase

Starting from the resolvable configuration, Gradle walks nodes, settles version conflicts, downloads the metadata it needs, then selects a variant per component by attribute matching. Two kinds of conflict surface here:

- Version conflicts: several versions of a module requested, reconciled by highest-wins, constraints, rich versions and selection rules. `dependencyInsight` explains them.
- Capability conflicts: two components declaring the same capability; only one can win.

The `dependencies` task is a per-configuration snapshot of this graph and doesn't show the variant chosen for each node.

### Artifact Phase

Gradle matches attributes over the artifact sets a selected variant exposes. If none matches, it tries to build a chain of registered artifact transforms; a directly matching artifact set always wins over a transform.

- `ArtifactView` re-runs selection over the resolved graph with different attributes: `withVariantReselection()` pulls parallel variants such as sources or javadoc from the same components, `lenient(true)` tolerates missing modules or artifacts, and `componentFilter` includes or excludes components.
- An artifact transform is an abstract `TransformAction` with an `@get:InputArtifact` input and `transform(TransformOutputs)`, optionally with `TransformParameters`, registered through `dependencies.registerTransform(...) { from.attribute(...); to.attribute(...) }`. Transforms run during resolution, before tasks, and are cached; `@Incremental` ones process only changed files.

Read results through the configuration's `incoming` (`FileCollection`, `ArtifactCollection`). `ResolvedConfiguration`, `LenientConfiguration` and their `ResolvedArtifact` and `ResolvedDependency` views are legacy.

`ENHANCED_GRAPH_ORDERING` previews the `DEFAULT`, `CONSUMER_FIRST` and `DEPENDENCY_FIRST` graph orderings and becomes the default in Gradle 10. Under it, classpath and artifact order can change, so don't rely on an implicit order.

## Metadata Formats and Sources

Which metadata served a node decides its transitives. Gradle Module Metadata (`.module`) carries the full variant model; a POM or `ivy.xml` carries the Maven or Ivy model. Per repository, Gradle looks for `.module`, then the POM or `ivy.xml`, then the bare artifact. A POM or Ivy file with the redirection marker sends Gradle to the paired `.module`; `metadataSources { ignoreGradleMetadataRedirection() }` turns that off for a repository. `metadataSources { gradleMetadata(); mavenPom(); ivyDescriptor(); artifact() }` customizes the search, and `artifact()` lets coordinates with no metadata file resolve. When the graph surprises you, `dependencyInsight` shows which source served the node.

## More info

- Dependency caching: `gradle_docs(path="userguide/dependency_caching.md")`
- Dynamic and changing versions: `gradle_docs(path="userguide/dependency_versions.md")`
- Dependency resolution overview: `gradle_docs(path="userguide/dependency_resolution.md")`
- Graph resolution: `gradle_docs(path="userguide/graph_resolution.md")`
- Artifact resolution: `gradle_docs(path="userguide/artifact_resolution.md")`; artifact views: `gradle_docs(path="userguide/artifact_views.md")`; transforms: `gradle_docs(path="userguide/artifact_transforms.md")`
- Consistent resolution: `gradle_docs(path="userguide/dependency_resolution_consistency.md")`
- Metadata formats: `gradle_docs(path="userguide/supported_metadata_formats.md")`
- Resolving specific artifacts: `gradle_docs(path="userguide/how_to_resolve_specific_artifacts.md")`
- Declaring dependencies: `gradle_docs(path="userguide/declaring_dependencies.md")`
- Gradle distribution dependencies: `gradle_docs(path="userguide/gradle_dependencies.md")`
- Lazy configuration and resolution practices: `gradle_docs(path="userguide/best_practices_tasks.md")`
- Viewing and debugging dependencies: `gradle_docs(path="userguide/viewing_debugging_dependencies.md")`
