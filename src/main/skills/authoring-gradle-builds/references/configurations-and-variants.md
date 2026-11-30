# Configurations and Variants

Declaring configurations, exposing variants, and sharing outputs between projects through dependency resolution. Diagnosing a resolution that picked the wrong variant, or none, is `advanced-gradle-dependencies`. Background: `gradle_docs(path="userguide/declaring_configurations.md")`, `gradle_docs(path="userguide/variant_aware_resolution.md")`.

## Roles

A configuration declares dependencies, resolves them, or is consumed by other projects, and it should do exactly one. Create custom ones with the role factories, which are lazy and fix the role:

```kotlin
configurations {
    val toolDeps = dependencyScope("toolDeps")          // declare dependencies here
    resolvable("toolClasspath") { extendsFrom(toolDeps.get()) }  // resolve them here
    consumable("toolElements")                         // expose a variant here
}
```

The factories exist from Gradle 8.4. With `register(...)` or on older Gradle, set all three of `isCanBeResolved`, `isCanBeConsumed` and `isCanBeDeclared`: each defaults to `true`, and a configuration left with all roles is the legacy kind that gets resolved or consumed by accident. Using a built-in configuration in a role it wasn't meant for (declaring on `runtimeClasspath`, resolving `implementation`) draws a deprecation warning; declare on the dependency scope and resolve the resolvable one.

## Attribute matching

Gradle picks a consumer's variant by comparing the attributes the consumer requests with each candidate variant's attributes:

- A candidate whose value for a requested attribute differs, and no compatibility rule accepts it, is eliminated.
- A candidate that lacks a requested attribute is not eliminated; it counts as missing that attribute and loses to a candidate that has it.
- An attribute only the producer carries doesn't eliminate anything.
- If several candidates remain and the disambiguation rules can't separate them, resolution fails as ambiguous. Give the variant you add an attribute value no other variant of the project has, and request it on the consumer side.

Built-in attributes (`Usage`, `Category`, `LibraryElements`, `Bundling`, the JVM version) cover most needs, and reusing `LibraryElements` with a new value, as below, is the documented way to add a variant. A custom attribute is `Attribute.of("com.example.platform", Platform::class.java)` with `Platform : Named`, set with `objects.named(...)`; define it once, in shared build logic, so producer and consumer use the same one.

## Sharing an output with another project

A task output another project needs goes on a consumable configuration and is resolved by the consumer. Reaching into the other project (`project(":producer").tasks["generateConfig"]`, its extensions, or its `Project`) configures it eagerly and breaks the configuration cache and isolated projects.

```kotlin
// producer/build.gradle.kts
val generateConfig = tasks.register<GenerateConfig>("generateConfig") {
    outputFile.set(layout.buildDirectory.file("generated/config.properties"))
}

configurations.consumable("generatedConfigElements") {
    attributes {
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named("generated-config"))
    }
}

artifacts {
    add("generatedConfigElements", generateConfig.flatMap { it.outputFile })
}
```

```kotlin
// consumer/build.gradle.kts
val generatedConfigDeps = configurations.dependencyScope("generatedConfigDeps")
val generatedConfig = configurations.resolvable("generatedConfig") {
    extendsFrom(generatedConfigDeps.get())
    attributes {
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named("generated-config"))
    }
}

dependencies {
    generatedConfigDeps(project(":producer"))
}

tasks.register<PrintConfig>("printConfig") {
    configFiles.from(generatedConfig)  // an @InputFiles ConfigurableFileCollection
}
```

Passing the task's output provider to `artifacts.add` carries the task dependency, so the producer task runs only when a consumer resolves the configuration. The task reads the files through its own input property in its action, never by resolving the configuration during configuration. The explicit form `project(path = ":producer", configuration = "generatedConfigElements")` also works but bypasses attribute matching; keep it for legacy builds. Recipe and background: `gradle_docs(path="userguide/how_to_share_outputs_between_projects.md")`.

## Feature variants and capabilities

A feature variant is optional functionality of one library, with its own dependencies, that consumers opt into by requesting its capability:

```kotlin
val cloud = sourceSets.create("cloud")
java {
    registerFeature("cloud") { usingSourceSet(cloud) }
}
dependencies {
    "cloudImplementation"(libs.aws.s3)
}
```

A capability says what a module provides; two modules in one graph with the same capability conflict, which is how a build expresses "only one of these logging backends". Use a feature variant when consumers opt in, an attribute when the right variant should be chosen automatically, and a capability when variants exclude each other. Publishing a feature variant goes through the component ([Artifact Publishing](artifact-publishing.md)); capability conflicts and their resolution are `advanced-gradle-dependencies`. Docs: `gradle_docs(path="userguide/how_to_create_feature_variants_of_a_library.md")`, `gradle_docs(path="userguide/component_capabilities.md")`.

To see what a project exposes, `using-gradle` runs its `outgoingVariants` task.
