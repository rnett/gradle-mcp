---
name: advanced-gradle-dependencies
description: Diagnoses and fixes hard Gradle dependency problems, covering no matching variant, attribute and capability conflicts, dependency verification and verification-metadata.xml, substitution and composite builds, component metadata rules, locking, repository content filtering, why a version was selected and who depends on a library. Use using-gradle for everyday dependency trees and updates, authoring-gradle-builds for ordinary declarations.
license: Apache-2.0
metadata:
  author: https://github.com/rnett/gradle-mcp
  version: "1.3.1"
---

# Advanced Gradle Dependency Engineering

You are here because a dependency resolved to the wrong thing, failed to resolve, or someone needs to know why it resolved the way it did. Resolution has many levers that can each change the winner (platforms, constraints, strict versions, capabilities, metadata rules, substitution, locks, repository order), so the usual mistake is to add a rule that makes the symptom go away while the real cause stays in the build, where it surfaces again on the next upgrade. The developer pays for that twice: once for the rule, once for untangling it later.

## Working a resolution problem

Read `gradle/wrapper/gradle-wrapper.properties` first: the variant model, lock behaviour and governance modes have changed across Gradle versions, and the `gradle_docs` pages to check against depend on it.

Reproduce the problem with the report that matches it before changing anything: `dependencyInsight` for a wrong winner or a failed match (with `--all-variants` to see every variant of a dependency that resolved), `outgoingVariants` on a producer you control to see what it actually exposes, and `inspect_dependencies` for the shape of the resolved graph. Run reporting tasks through the `gradle` tool with `captureTaskOutput` set to the task path, for example `commandLine=[":app:dependencyInsight", "--dependency", "guava", "--configuration", "runtimeClasspath"]` with `captureTaskOutput=":app:dependencyInsight"`. When the question is what a third-party component publishes (its variants, attributes, capabilities), the source tools can't answer it, since they fetch only sources jars. Once the dependency resolves, `dependencyInsight --all-variants` lists each of its variants with its attributes, but no capabilities. A failed match prints the failure instead, naming each candidate variant and the attribute that ruled it out, and a capability conflict's failure names the capability and both modules. The full published list, capabilities included, is the component's Gradle Module Metadata, the `<name>-<version>.module` file published beside its jar in the repository; don't look for it in the Gradle cache, which may hold the jar without it. A POM-only component has none, and Gradle derives its variants from the POM (`gradle_docs(path="userguide/variant_attributes.md#sec:maven-mapping-to-variants")`).

From the report, name the mechanic: variant matching, a capability conflict, wrong published metadata, version selection, substitution or a composite, locking, or repository provenance. Load the reference for it, confirm the exact rule DSL against `gradle_docs(query="tag:dsl <block>")`, and make the smallest change on the side that is wrong (producer or consumer, settings or project). Then re-run the same report. A rule that doesn't change the outcome means the mechanic was misidentified; take it out rather than stacking a second rule on top.

When resolution behaves differently between local and CI, a published [Build Scan](https://develocity.ai/product/build-scan/) / [Develocity Analytics](https://develocity.ai/product/develocity-analytics/) can expose resolution and repository differences across builds for comparison. Develocity publishes an [llms.txt](https://develocity.ai/llms.txt) catalog and serves its product pages as Markdown when fetched with `Accept: text/markdown`.

## Why this version, and who depends on it

| Question | How to answer it |
| --- | --- |
| Why this version? | `dependencyInsight` for the module and configuration; its selection reasons ("By conflict resolution", "By constraint", "Forced", "Selected by rule") name the lever. `inspect_dependencies` prints a shorter form of the same reason in parentheses after each coordinate, and ` (was <version> in <configuration>)` when a configuration resolves a different version than the one it extends. An `[UPDATE AVAILABLE: x]` marker says a newer release exists, not why the current one won. |
| Who depends on X? | One `inspect_dependencies` call with `dependency` set to a full-string regex over `group:name:version[:variant]`, such as `com\.google\.guava:guava(:.*)?` (the optional tail also matches an unresolved `group:name`), and `includeConsumers=true`. Under each matching node a `Consumers:` block lists its direct parents as `- <coordinate> (variant: …) (from: <configuration>)`. A direct declaration has no `Consumers:` block; the configuration it sits under is its consumer. `includeConsumers=true` already processes the full graph, so `onlyDirect` needs no setting. |
| What does a change to X affect? | The same filtered call: the tree keeps only the branches that lead to a match, so each configuration shows every path from a declaration down to X. A `(*)` marks a node already listed whose subtree isn't repeated. |

## What catches people out

Declaration order is search order. The first repository that has a module's metadata supplies all of that module's artifacts, and later repositories aren't consulted for it. Fix provenance with content filters or `exclusiveContent` (see [Repository Governance](references/repository-governance.md)) rather than by reordering, which only moves the problem.

Repositories declared inside a POM are ignored; Gradle uses only the repositories the build declares. A library that names its own repository in its POM resolves only after that repository is declared in the build, ideally behind a content filter for the library's group.

Locked versions are added as `strictly()` constraints. A direct declaration lower than the locked version resolves to the locked one, and a declaration higher than it fails resolution. The fix is a reviewed `--write-locks` run, not removing the lock or widening the declaration; `--refresh-dependencies` doesn't touch lock state.

A composite build substitutes an included build's project for any external dependency matching its `group:name`, whatever version was requested, so don't look for a version match when substitution does or doesn't fire. The main build's own projects aren't substitutable this way unless the build includes itself with `includeBuild(".")`.

Variant matching looks only at attributes; variant names appear in error messages but play no part in selection, so read the attributes each candidate carries. "No matching variant" and "ambiguous variant" fail at different stages (compatibility versus disambiguation), and a rule for one stage does nothing for the other. Attributes are typed (`Attribute.of(name, type)`), so when a requested and an offered attribute look identical, compare their types too.

Dependency verification is set up only when the developer asks for supply-chain hardening, because every later dependency change then needs a metadata update. Once it is on, a verification failure is something to review (new key, changed checksum, missing entry), never a reason to pass `--dependency-verification=off` or switch to lenient mode.

## References

| When | Read |
|---|---|
| A variant doesn't match, is ambiguous, or attributes disagree; reading `dependencies` and `dependencyInsight` output | [Variant Resolution Diagnostics](references/variant-resolution-diagnostics.md) |
| Enabling, repairing or running dependency verification in CI (`verification-metadata.xml`, PGP keys, checksums) | [Dependency Verification](references/dependency-verification.md) |
| Published metadata is wrong, or version selection needs a policy: component metadata rules, selection rules, rich versions, constraints, alignment, excludes | [Component Metadata Rules](references/component-metadata-rules.md) |
| A dependency should resolve to something else, or a composite build isn't substituting | [Substitution and Composites](references/substitution-and-composites.md) |
| Feature variants, capability conflicts, configuration roles | [Feature Variants and Capabilities](references/feature-variants-and-capabilities.md) |
| Lock modes, what a lockfile covers, why a locked build fails | [Dependency Locking Deep Dive](references/dependency-locking-deep-dive.md) |
| Catalogs beyond everyday entries: bundles, plugins, multiple catalogs, catalog versus platform | [Advanced Version Catalogs](references/advanced-version-catalogs.md) |
| `dependencyResolutionManagement` modes, content filtering, `exclusiveContent`, repository types and credentials | [Repository Governance](references/repository-governance.md) |
| Cache TTLs and freshness, consistency across configurations, graph versus artifact phase, transforms, metadata sources | [Resolution Mechanics](references/resolution-mechanics.md) |

## When another skill fits better

- `using-gradle`: running builds, everyday dependency trees and updates, a one-line version bump, and command-line flags such as `--refresh-dependencies` or `--offline`.
- `authoring-gradle-builds`: ordinary dependency and repository declarations, catalog basics, turning locking on, declaring `includeBuild`, and the basics of configurations and variants.
