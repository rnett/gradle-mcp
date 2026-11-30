# Feature Variants and Capabilities

Feature-variant selection, configuration roles and capability conflicts, beyond the declarative basics in `authoring-gradle-builds`' [Configurations and Variants](../../authoring-gradle-builds/references/configurations-and-variants.md).

## Feature Variants

A feature variant adds optional functionality to a project, such as a "cloud" implementation, without a separate project. `registerFeature` creates its source set wiring and configurations:

```kotlin
java {
    registerFeature("cloud") {
        usingSourceSet(sourceSets["cloud"])
    }
}
```

A consumer opts in by requesting the feature's capability, so feature variants are selected by capability rather than by attribute matching. The hard questions are usually how consumers select a feature and how its capability interacts with others.

## Configuration Roles

A configuration is declarable (holds declarations, such as `implementation`), resolvable (produces a classpath) or consumable (exposes artifacts, such as `apiElements`). A feature variant creates configurations in all three roles. A configuration used in a role it wasn't meant for causes resolution failures and configuration cache problems, so create custom ones with the role factories (`dependencyScope`, `resolvable`, `consumable`), which also register lazily.

Plugin families add their own configurations (Android's `debugImplementation`, Multiplatform's `commonMainImplementation`), so don't assume the Java names on other builds.

Resolving another project's configuration directly, or resolving anything at configuration time, is an unsafe access that breaks the configuration cache; replace it with a variant-aware project dependency.

## Capabilities and Conflict Resolution

A capability names a piece of functionality, for two purposes that are easy to confuse:

- Mutual exclusion: several incompatible implementations (logging backends, say) declare the same capability, so only one can be selected.
- Alternate implementation: a module declares the capability of the module it stands in for, so a request for the original can be met by the replacement.

A capability conflict occurs when resolution selects more than one module declaring the same capability. `dependencyInsight --all-variants` shows which modules carry it and why each was pulled in. Decide which provider should win for the configuration, then use the smallest lever: correct the capability declaration, choose through alignment or a platform, or remove the second provider. Forcing a version doesn't settle a capability conflict.

Every component carries an implicit capability equal to its `group:name:version`, and the version takes part in selection.

Declaring capabilities so conflicts surface:

- For relocated modules or alternate implementations, add them with a component metadata rule (`addCapability(...)`).
- On a local consumable variant, use `outgoing { capability(...) }`. Once any explicit capability is declared, all of them must be listed, including the implicit one.

Settle a conflict in the build with `resolutionStrategy.capabilitiesResolution.withCapability("g:a") { selectHighestVersion() }`, or `select(candidate)` with `because(...)`. Only candidates already in the conflict can be selected.

## More info

- Component capabilities: `gradle_docs(path="userguide/component_capabilities.md")`
- Feature variants of a library: `gradle_docs(path="userguide/how_to_create_feature_variants_of_a_library.md")`
- Declaring configurations and roles: `gradle_docs(path="userguide/declaring_configurations.md")`
- Dependency configurations: `gradle_docs(path="userguide/dependency_configurations.md")`
- Resolving conflicts through capabilities: `gradle_docs(path="userguide/dependencies_intermediate.md")`
- Variant diagnostics: [Variant Resolution Diagnostics](variant-resolution-diagnostics.md)
