# Variant Resolution Diagnostics

Why a variant was or wasn't selected, and how to read the reports that show it. When the question is only which version won or what the resolved graph looks like, `using-gradle` covers it.

## Attributes and the Variant Model

A variant is a consumable configuration carrying a set of typed attributes. Resolution selects a producer variant by comparing its attributes with the ones the consumer's resolvable configuration requests. Variant names play no part in matching.

Keep the attribute set small and shared between producer and consumer, with custom attributes defined once in a convention plugin or shared model, and give the producer a fallback value so an unqualified consumer still matches. Ad hoc string keys per project, or a built-in attribute overloaded with project-specific meaning, are the usual source of puzzles.

Standard attribute axes and the compatibility each carries:

- `org.gradle.usage`: the main purpose (`java-api` is compatible with `java-runtime`, not the reverse).
- `org.gradle.category`: the kind of component (`library`, `platform`, `documentation`).
- `org.gradle.libraryelements`: contents of a library (`jar` is compatible with `classes`).
- `org.gradle.dependency.bundling`: `external` or `embedded`.
- `org.gradle.jvm.version` (lower is compatible with higher) and `org.gradle.jvm.environment` (`standard-jvm`, `android`).
- `org.gradle.docstype`: contents of a documentation variant.

Custom attributes are created with `Attribute.of(name, type)`. When a requested attribute's type differs from the producer's declared type, the names look identical in the error but the attributes don't match.

Maven POM and Ivy modules are mapped onto variants: a POM maps to `api` and `runtime` variants, and an Ivy module to one variant per configuration. This matters when the puzzle involves an external module rather than a project you control.

## Compatibility Rules versus Disambiguation Rules

The two rule families act at different stages of selection:

- Compatibility rules decide whether a producer variant can satisfy the consumer at all. A requested value is compatible when it equals the candidate's value or a compatibility rule accepts it, and an attribute present on only one side doesn't disqualify a variant.
- Disambiguation rules choose among several compatible variants. If candidates remain tied after them, resolution fails with an ambiguous-variant error.

"No matching variant" is a compatibility failure; "ambiguous variant" is a disambiguation failure. A disambiguation rule can't fix the first and a compatibility default can't fix the second, so decide which stage failed before writing a rule.

## The `outgoingVariants` Report

`outgoingVariants` prints every consumable variant a project exposes, with attributes, capabilities and artifacts. Run `:producer:outgoingVariants` through the `gradle` tool with `captureTaskOutput=":producer:outgoingVariants"` when an error names a producer you control, and check whether a fallback value is present.

## `dependencyInsight --all-variants`

`dependencyInsight` explains why a dependency was selected. For a dependency that resolved, `--all-variants` also lists its selected and unselected variants, each with its provided attributes against the requested ones:

```text
:app:dependencyInsight --dependency <module> --configuration <configuration> --all-variants
```

Run it with `captureTaskOutput` set to the `dependencyInsight` task path and compare the requested attributes with each candidate's. A failed match prints the same with or without the flag: the dependency marked FAILED and the failure, which for "No matching variant" names each candidate variant and the attribute that ruled it out.

## Reading the `dependencies` and `dependencyInsight` Reports

`dependencies` shows what resolved; `dependencyInsight` shows why.

- `dependencies` renders the resolved tree per configuration. `(*)` marks a subtree already shown, `(c)` a dependency constraint rather than a dependency, and `(n)` an element that couldn't be resolved. Narrow it with `--configuration` (abbreviations like `tRC` work), and list configurations and their roles with `resolvableConfigurations`.
- `dependencyInsight` takes `--dependency`, `--configuration`, `--single-path` (one path to the dependency) and `--all-variants`.

The selection reasons point at the lever:

- "Was requested": a declaration, often with its `because(...)` note.
- "By conflict resolution": several versions were requested and the highest won.
- "By constraint" and "By ancestor": a constraint or a `strictly` rich version took part.
- "Selected by rule" or "Rejection … by rule": a selection rule chose or rejected a candidate.
- "Forced": an enforced platform or resolution strategy pinned the version.

A [Build Scan](https://develocity.ai/product/build-scan/) (`--scan`) renders the same tree and insights as a shareable report, useful for comparing local and CI resolution. Publishing one needs the developer's authorization (`using-gradle` covers this).

## Variant-Aware Sharing Between Projects

Sharing a non-default artifact between projects is a producer and consumer pairing built on attributes:

- Producer: a custom `consumable` configuration carrying distinguishing attributes, with the artifact attached through `artifacts { add(...) }`. Check it with `outgoingVariants`.
- Consumer: a declaration-only (`dependencyScope`) configuration and a `resolvable` one wired through `extendsFrom`, requesting the same attributes. Check it with `resolvableConfigurations`.
- Fallback: when a producer lacks the special variant, an `AttributeCompatibilityRule` on `attributesSchema` keeps the requested value compatible with the plain default (for example `instrumented-jar` with `jar`).
- When it fails to resolve, check attribute compatibility on both sides, that the artifact is actually declared, and that no other configuration shadows it.

## More info

- Attribute compatibility and disambiguation rules: `gradle_docs(path="userguide/variant_attributes.md")`
- The selection algorithm step by step: `gradle_docs(path="userguide/variant_aware_resolution.md")`
- Viewing and debugging dependencies: `gradle_docs(path="userguide/viewing_debugging_dependencies.md")`
- Declaring configurations and attributes: `gradle_docs(path="userguide/declaring_configurations.md")`
- Sharing outputs between projects: `gradle_docs(path="userguide/how_to_share_outputs_between_projects.md")`
- Dependency configurations: `gradle_docs(path="userguide/dependency_configurations.md")`
- Authoring the configuration and variant model: `authoring-gradle-builds`'s [Configurations and Variants](../../authoring-gradle-builds/references/configurations-and-variants.md)
