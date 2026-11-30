# Advanced Version Catalogs

Catalog work beyond everyday entries: bundles and plugins at scale, multiple catalogs, catalogs versus platforms, accessor collisions. Catalog basics and consuming accessors are in `authoring-gradle-builds`' [Dependencies and Catalogs](../../authoring-gradle-builds/references/dependencies-and-catalogs.md).

## Bundles, Plugins and Aliases

- A bundle should name a real unit of functionality that is always declared together, not a grab-bag of unrelated or optional dependencies.
- Plugins go in `[plugins]` and are applied with `alias(libs.plugins.<alias>)` in the `plugins {}` block, so plugin versions live in one place.
- Kebab-case aliases become dotted accessors (`kotlin-stdlib` becomes `libs.kotlin.stdlib`). Renaming an alias regenerates the accessors and touches every consumer, so pick stable names.

## Multiple Catalogs

Add another catalog only when a set of dependencies has its own ownership, repository scope or release cadence. Register it in settings and consume it through its accessors. An included build such as `build-logic` doesn't receive the root build's catalog; import it explicitly, and share versions with build logic only when both have the same compatibility contract.

## Catalog versus Platform

A catalog centralizes coordinates for authoring: its versions are requested like any local declaration and enforce nothing. A platform is a graph component that applies versions, propagates them transitively and takes part in resolution. So a platform or strict constraint can change the version a catalog asked for, and only `enforcedPlatform` or a strict constraint overrides it. When the resolved version differs from the catalog's, check `dependencyInsight` for the platform or constraint rather than editing the catalog.

A robust combination is a catalog for coordinates plus a `java-platform` module carrying the constraints, consumed with `platform(project(":platform"))` beside the catalog accessors.

## Platform Mechanics

`platform(...)` marks the dependency as a platform (`org.gradle.category=platform`) and treats the BOM's entries as constraints that apply only if the module is present. It endorses strict versions by default; `doNotEndorseStrictVersions()` turns that off. `enforcedPlatform(...)` overrides every version and is transitive to consumers, so reusable libraries should prefer `strictly` rich versions.

The `java-platform` plugin builds platforms:

- It can't be combined with `java` or `java-library` in the same project.
- Versions go in `constraints { api(...); runtime(...) }`; a plain dependency fails unless `javaPlatform { allowDependencies() }` is set.
- It composes: import another BOM as `api(platform(...))` (needs `allowDependencies()`), constrain local projects with `api(project(":x"))`, and share versions with subprojects through `api(platform(project(":platform")))`.
- With `maven-publish` and `from(components["javaPlatform"])` it publishes a BOM, consumed with `platform` or `enforcedPlatform`.

## Accessors and Entries

Catalog entries hold only group, name and version: no classifier, artifact type, exclude or capability. Add those at the consumption site, with `variantOf(libs.<alias>) { classifier("test-fixtures") }` or an `artifact { name = ...; type = "aar" }` block.

Accessor names must not collide. `versions`, `bundles`, `plugins`, `extensions` and `class` are reserved, and a single-segment alias can collide with a subgroup of the same name.

`from(...)` imports a catalog from a file or from one published with the `version-catalog` plugin, and allows overriding its versions; keep to one import per catalog. Pass the provider (`Provider<MinimalExternalModuleDependency>`) to Gradle APIs that accept it rather than calling `.get()`, because the unwrapped type isn't always the selector those APIs expect.

## Catalog Failures

Most catalog failures are configuration-time errors, not resolution surprises:

- Accessor clashes and reserved names: rename the alias.
- An undefined `version.ref` or bundle member, or malformed notation: check the alias against `[versions]`, `[libraries]` and `[plugins]`.
- Very large catalogs hit a JVM limit of about 32,000 entries and need splitting; imported files must exist and use a TOML format the wrapper's Gradle supports.

## More info

- Version catalogs: `gradle_docs(path="userguide/version_catalogs.md")`
- Catalog problems: `gradle_docs(path="userguide/how_to_fix_version_catalog_problems.md")`
- Catalogs and platforms together: `gradle_docs(path="userguide/centralizing_catalog_platform.md")`; overview: `gradle_docs(path="userguide/centralizing_dependencies.md")`
- Platforms: `gradle_docs(path="userguide/platforms.md")`; the `java-platform` plugin: `gradle_docs(path="userguide/java_platform_plugin.md")`
- Coordinates and versions: `lookup_maven_versions`
