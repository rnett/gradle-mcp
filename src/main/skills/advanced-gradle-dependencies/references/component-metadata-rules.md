# Component Metadata Rules

Correcting a resolution outcome when published metadata is missing or wrong, or when version selection needs a policy the default "highest wins" doesn't give. Normal conflict resolution selects the highest requested version, but platforms, strict constraints, capabilities and metadata rules can all change the winner, so confirm which one is in play with `dependencyInsight` before adding another.

## Contents

- [Correcting Published Metadata](#correcting-published-metadata)
- [Dependency Selection Rules](#dependency-selection-rules)
- [Rich Versions](#rich-versions)
- [Dependency Constraints](#dependency-constraints)
- [Choosing a Version Lever](#choosing-a-version-lever)
- [Version Alignment](#version-alignment)
- [Other Resolution Rules](#other-resolution-rules)
- [More info](#more-info)

## Correcting Published Metadata

A component metadata rule changes how a component's metadata is seen during resolution, without republishing it. It never changes the published artifact, which makes it the tool when you can't fix the upstream publication. Rules are registered in `dependencies { components { ... } }`, scoped by module:

```kotlin
dependencies {
    components {
        withModule("com.example:some-lib") {
            // correct or augment this module's metadata
        }
    }
}
```

Typical corrections: declare a status or status scheme (`integration` and `release` by default; a custom scheme can add levels) so status-based selection works; add attributes the metadata omitted; remove a wrong dependency or capability; add a capability so a conflict surfaces; or reshape the variants.

The modifiable-parts API underpins most corrections: `allVariants` changes every variant, `withVariant(name)` one of them, and `addVariant(name)` or `addVariant(name, base)` adds a variant from scratch or as a copy. Within a variant you can adjust `attributes`, `withCapabilities`, `withDependencies`, the artifacts and the status. This is how classified jars become explicit variants, Ivy modules learn their variants, and missing capabilities are added.

Write rules as a `ComponentMetadataRule` class annotated `@CacheableRule` so results are cached instead of re-run on every resolution. Rule instances are isolated: pass inputs through `params(...)` at registration (each must be `Serializable` or a known Gradle type) and inject services such as `ObjectFactory` through an `@Inject` constructor.

Rules declared in settings apply to the whole build: `dependencyResolutionManagement { components { ... } }`, with `rulesMode` choosing between settings and project rules (`PREFER_PROJECT` by default, `PREFER_SETTINGS`, or `FAIL_ON_PROJECT_RULES`).

A metadata rule is the wrong tool for behaviour that belongs to the consuming build; that is a selection rule or a constraint. Scope a rule to the affected module rather than widening it.

## Dependency Selection Rules

A selection rule (`ComponentSelectionRule`) changes which candidate versions are eligible during selection. It is registered in the configuration's `resolutionStrategy`:

```kotlin
configurations.all {
    resolutionStrategy {
        // e.g. select only 2.x releases, or reject a known-bad version
    }
}
```

Use it to accept only stable releases for a module, reject a known-bad version without pinning a global one, or apply a policy the highest-version rule wouldn't. It is narrower than `force` and fits better than a strict constraint when the policy is "reject these candidates" rather than "pin exactly this".

## Rich Versions

Besides an exact version, a declaration can use a dynamic version (`latest.release`, `latest.integration`), a changing one (`-SNAPSHOT`), a Maven range (`[1.0, 2.0[`, where `[`/`]` are inclusive and `(`/`)` exclusive) or a prefix (`1.+`). Dynamic and changing versions are rechecked after a cache TTL ([Resolution Mechanics](resolution-mechanics.md#caching-and-freshness)).

`version { ... }` combines strengths, strongest first:

- `strictly` (or `!!`): only these versions are accepted; it can downgrade, overrides `require`, and fails resolution if nothing fits. Prefer a range here (`strictly("[1.7, 1.8[")`).
- `require`: the minimum, which conflict resolution may raise. A plain direct declaration means this.
- `prefer`: used only when nothing stronger and non-dynamic is given.
- `reject`: excludes specific versions and fails if one would be selected.

`strictly("[1.7, 1.8[")` with `prefer("1.7.25")` keeps resolution inside a range while preferring one version. Platforms endorse strict versions by default.

## Dependency Constraints

`constraints { ... }` inside `dependencies` sets a version requirement without adding the module; it applies only when the module appears in the graph. Constraints aren't strict by default, can carry rich versions and a `because(...)`, and apply transitively, so one place can govern a whole graph. They reach consumers only through Gradle Module Metadata, not Maven or Ivy, and version catalogs can't declare them; centralizing constraints is a platform's job ([Version Alignment](#version-alignment)).

## Choosing a Version Lever

Resolution upgrades to the highest requested version, so a transitive can drift forward silently. Pick a lever by scope:

- `resolutionStrategy.force("g:n:ver")`: configuration-wide, overrides every request and constraint; the bluntest tool.
- `strictly` on a declaration or constraint: the narrowest pin.
- A constraint: graph-wide and conditional on the module being present; `constraints { implementation("g:n:new") { because("...") } }` upgrades a transitive without declaring it.
- A selection rule: which candidates are eligible.

To downgrade, use `version { strictly("older") }`, which fails if something requires a higher version, or `strictly("[1.9, 2.0[")` with `prefer("1.9")`. Before downgrading, check with `dependencyInsight` whether a platform or `enforcedPlatform` is the real pin; a rule on top of an enforced platform only hides the cause.

`resolutionStrategy.failOnVersionConflict()` makes drift fail the build instead of upgrading silently. Locking is the reviewed option for a reproducible graph ([Dependency Locking Deep Dive](dependency-locking-deep-dive.md)).

Capability conflicts are a different kind of conflict, settled with `resolutionStrategy.capabilitiesResolution.withCapability("g:n") { selectHighestVersion() }` ([Feature Variants and Capabilities](feature-variants-and-capabilities.md)).

## Version Alignment

Modules of one logical group drift apart when transitives pull different versions. To move them together:

- A published platform: `implementation(platform("g:bom:ver"))`.
- A virtual platform when no BOM is published: a `ComponentMetadataRule` calling `belongsTo("g:virtual-platform:${id.version}")`, registered with `components.all(...)`.
- Local co-versioned modules: a `java-platform` module with constraints on the projects, consumed as `api(platform(project(":platform")))`.

## Other Resolution Rules

Resolution-strategy rules act directly on the engine and can hide real changes, such as a new dependency appearing. For libraries prefer constraints and metadata rules; use these when those aren't enough:

- Module replacement: `dependencies { modules { module("g:a") { replacedBy("g2:a2", "reason") } } }` declares a renamed module the winner during conflict resolution. This is separate from capabilities.
- `transitive = false` on a declaration limits scope; `eachDependency` rules implement custom versioning schemes or deny versions; configurations can supply default dependencies when nothing is declared.

Substitution is in [Substitution and Composites](substitution-and-composites.md).

### Excluding Transitive Dependencies

`exclude(group = ..., module = ...)` on a declaration drops a transitive from that declaration only. An exclusion works only if every dependency that pulls the target excludes it; one requirer without it brings it back. Find the requirers with the `dependencies` task and exclude on each, matching the actual coordinate (`commons-collections` and `commons-collections4` are different modules). Prefer a constraint (to change a version), a metadata rule (to remove a wrongly declared dependency) or capabilities (for mutually exclusive implementations) before excluding.

## More info

- Resolution rules: `gradle_docs(path="userguide/resolution_rules.md")`
- Component metadata rules: `gradle_docs(path="userguide/component_metadata_rules.md")`
- Declaring versions and rich versions: `gradle_docs(path="userguide/dependency_versions.md")`
- Dependency constraints: `gradle_docs(path="userguide/dependency_constraints.md")`; conflicts: `gradle_docs(path="userguide/dependency_constraints_conflicts.md")`
- Preventing accidental upgrades: `gradle_docs(path="userguide/how_to_prevent_accidental_dependency_upgrades.md")`
- Downgrading transitives: `gradle_docs(path="userguide/how_to_downgrade_transitive_dependencies.md")`
- Upgrading transitives: `gradle_docs(path="userguide/how_to_upgrade_transitive_dependencies.md")`
- Enforcing versions and capability conflicts: `gradle_docs(path="userguide/dependencies_intermediate.md")`
- Aligning versions: `gradle_docs(path="userguide/how_to_align_dependency_versions.md")`
- Excluding transitives: `gradle_docs(path="userguide/how_to_exclude_transitive_dependencies.md")`
- Viewing and debugging dependencies: `gradle_docs(path="userguide/viewing_debugging_dependencies.md")`
