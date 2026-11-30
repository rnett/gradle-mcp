# Dependencies and Catalogs

Dependency declarations, version catalogs, repositories and version policy, as written into the build. Running a resolution, reading the graph and finding updates belong to `using-gradle`; resolution rules, verification, substitution and repository governance belong to `advanced-gradle-dependencies`.

- [Coordinates and versions](#coordinates-and-versions)
- [Version catalogs](#version-catalogs)
- [Declarations](#declarations)
- [Repositories](#repositories)
- [Version policy: constraints, platforms, exclusions](#version-policy-constraints-platforms-exclusions)
- [Dynamic versions and SNAPSHOTs](#dynamic-versions-and-snapshots)
- [Dependency verification](#dependency-verification)
- [Removing a dependency](#removing-a-dependency)

## Coordinates and versions

Look a coordinate up before writing it: `lookup_maven_versions` with `group:artifact` returns its release history, so pick an exact released version from it rather than inventing a coordinate from a package name or a version from memory.

A declared version is a request, not the version the build gets. Conflict resolution, constraints, platforms, capabilities and resolution rules can pick another, so when the question is what actually resolves, inspect the graph (`inspect_dependencies`, through `using-gradle`) instead of reading the declaration.

## Version catalogs

The TOML format, its four tables (`[versions]`, `[libraries]`, `[bundles]`, `[plugins]`), `version.ref` and the generated accessors are in `gradle_docs(path="userguide/version_catalogs.md")`. What goes wrong in practice:

- When the project has a catalog, new dependencies go into it; a GAV string in a build script beside a catalog splits the version source.
- Dashes, underscores and dots in an alias become dots in the accessor (`retrofit-core` is `libs.retrofit.core`). Renaming an alias renames the accessor, so update every use in the same change, and read the TOML rather than guessing an accessor's spelling.
- An alias with a second hard-coded version for the same module, or one family split across catalogs, gives two version sources that drift apart.
- An included build, `build-logic` included, does not see the root build's catalog. Import it in that build's `settings.gradle.kts`:

  ```kotlin
  dependencyResolutionManagement {
      versionCatalogs {
          create("libs") {
              from(files("../gradle/libs.versions.toml"))
          }
      }
  }
  ```

- Add a second named catalog only for a separate owner or release cadence; register it under `dependencyResolutionManagement.versionCatalogs` the same way.

Catalogs are stable from Gradle 7.4. On 7.0 to 7.3 they are experimental: keep an existing one, but don't introduce one there.

## Declarations

Use the catalog accessor, and without a catalog a single `"group:name:version"` string. The multi-string or map notation (`implementation(group = "org", name = "foo", version = "1.0")`) is deprecated since Gradle 9.1 and stops working in Gradle 10, so convert it when you touch it rather than copying it.

Pick the narrowest configuration that supplies the classpath: `implementation` by default, `api` only for types consumers see in your public API, `compileOnly` for APIs supplied at runtime by something else, `runtimeOnly` for providers, `test*` for test code. Don't declare the Kotlin standard library when the Kotlin Gradle Plugin already adds it. How configurations and variants relate is in [Configurations and Variants](configurations-and-variants.md).

## Repositories

Declare repositories once, in `settings.gradle.kts`:

```kotlin
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        maven {
            name = "company"
            url = uri("https://repo.example.com/releases")
            content {
                includeGroupByRegex("com\\.example(\\..*)?")
            }
        }
    }
}
```

Repository order is search order: Gradle takes a module from the first repository that has it. An unfiltered private repository can therefore shadow public artifacts, so give every repository beyond a single trusted one a `content {}` filter, and don't reorder repositories as a diagnostic move. Identical coordinates don't prove an identical artifact. Repository governance beyond this (exclusive content, modes, mirrors) is in `advanced-gradle-dependencies`.

## Version policy: constraints, platforms, exclusions

- A constraint (`dependencies { constraints { implementation("g:a:v") { because("...") } } }`) sets a version policy without adding the module to the graph. Say why in `because`; the reason shows up in the dependency reports.
- `strictly(...)` rejects every other version and can make a graph that would otherwise resolve fail, so use it only when other versions must be refused.
- A BOM through `platform(...)` aligns a family; `enforcedPlatform(...)` forces its versions on consumers too, which is rarely what a library wants.
- Exclude a transitive module at the one declaration that brings it in, for a verified reason, and check that the library still works without it.
- Don't reach for `force` or an exclusion before looking at why the version was selected.

Details: `gradle_docs(path="userguide/dependency_constraints_conflicts.md")`, `gradle_docs(path="userguide/platforms.md")`.

## Dynamic versions and SNAPSHOTs

Dynamic selectors (`1.+`, `latest.release`) and changing modules (`-SNAPSHOT`) make the resolved graph depend on cache state and repository availability; commit exact releases. Gradle caches dynamic and changing versions for 24 hours by default, so rerunning a build doesn't recheck the repository. Refreshing once is the `--refresh-dependencies` flag (`using-gradle`); changing the cache TTL in the build is `advanced-gradle-dependencies`. Background: `gradle_docs(path="userguide/dependency_caching.md")`.

## Dependency verification

Verification (`gradle/verification-metadata.xml`) authenticates artifact bytes and signatures; locking pins versions ([Dependency Locking](dependency-locking.md)). Neither replaces the other. Turn verification on only when the user asks for supply-chain hardening, and say first what it costs: every dependency change then needs a metadata update, and missing or stale metadata blocks resolution. The implementation, key and checksum workflows and repair belong to `advanced-gradle-dependencies`. Once it is on, a verification failure is reviewed, not bypassed with `--dependency-verification=off` or lenient mode.

## Removing a dependency

Remove consumers before catalog entries, since a catalog alias can have consumers in other projects and in build logic:

1. Remove the declaration from every build script and convention plugin that uses it; search all projects and build logic for the alias and the GAV.
2. Remove the `[libraries]` alias and any `[bundles]` membership once nothing uses them.
3. Remove the `[versions]` entry once no library or plugin references it.
4. Remove a repository or its content filter only if no remaining dependency needs it.
5. Have `using-gradle` check the affected compile, runtime and test classpaths; a successful compile doesn't cover runtime or tests.
