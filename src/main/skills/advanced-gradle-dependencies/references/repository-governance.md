# Repository Governance

Where dependencies may come from: settings-level repository modes, content filtering, `exclusiveContent`, repository types and credentials. Ordinary repository declarations are in `authoring-gradle-builds`' [Dependencies and Catalogs](../../authoring-gradle-builds/references/dependencies-and-catalogs.md).

## Contents

- [Search Order and Provenance](#search-order-and-provenance)
- [`dependencyResolutionManagement` Modes](#dependencyresolutionmanagement-modes)
- [Content Filtering](#content-filtering)
- [`exclusiveContent`](#exclusivecontent)
- [Repository Types and Layouts](#repository-types-and-layouts)
- [Protocols and Authentication](#protocols-and-authentication)
- [More info](#more-info)

## Search Order and Provenance

Declaration order is search order. The first repository that has a module's metadata supplies all of that module's artifacts; later repositories aren't consulted for it. Which repository wins a coordinate is therefore decided by position unless content filters or `exclusiveContent` say otherwise. `dependencyInsight` shows which repository supplied it.

Changing the order to fix a provenance problem only moves it; an unfiltered repository relying on order is the same problem waiting. Fix provenance with a filter or exclusivity.

Plugins resolve from a separate set, `pluginManagement.repositories` in settings (default `gradlePluginPortal()`), and project dependencies ignore the plugin repositories.

## `dependencyResolutionManagement` Modes

`dependencyResolutionManagement` in `settings.gradle.kts` centralizes repository policy:

```kotlin
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
    }
}
```

- `PREFER_PROJECT` (the default): a project's own `repositories { }` block is used instead of the settings repositories.
- `PREFER_SETTINGS`: settings repositories are used and project declarations are ignored.
- `FAIL_ON_PROJECT_REPOS`: a project-level declaration fails the build.

`FAIL_ON_PROJECT_REPOS` is the strongest guarantee that every project resolves through the same repositories, and the mode that stops an ad hoc project repository from shadowing trusted content.

## Content Filtering

Content filters limit which modules a repository may serve:

```kotlin
maven {
    name = "company"
    url = uri("https://repo.example.com/releases")
    content {
        includeGroupByRegex("com\\.example(\\..*)?")
    }
}
```

An `include` means the repository serves only what is included; an `exclude` means everything except that; both together keep what is included and not excluded. A filter that leaves out groups the repository really serves is a false guarantee, and an unfiltered private repository beside Maven Central is the classic shadowing risk.

Release and snapshot routing is a separate dimension: `mavenContent { releasesOnly() }` or `snapshotsOnly()` restricts a Maven repository to one kind, which fixes a repository returning an unexpected snapshot.

## `exclusiveContent`

`exclusiveContent` binds a filter to specific repositories so that only they may serve the included groups or modules:

```kotlin
repositories {
    exclusiveContent {
        forRepository { maven { url = uri("https://repo.company.com") } }
        filter {
            includeGroup("com.company")
        }
    }
}
```

Use it when a group must come from exactly one repository, such as an internal group that must never resolve from a public mirror. A plain filter or repository order doesn't give exclusivity; only this does.

Using `exclusiveContent` inside `pluginManagement` makes declaring `buildscript.repositories` fail the build.

## Repository Types and Layouts

Repositories declared inside POM metadata are ignored; Gradle uses only the repositories the build declares. A dependency therefore can't pull in an unverified repository, and a library that names its own repository in its POM needs that repository declared in the build.

`mavenLocal()` is a Maven cache rather than a repository: origins can't be verified, it isn't cached by Gradle, and artifacts can be overwritten under the same coordinates. Keep it out of production repository sets; when it can't be avoided, scope it to the modules that need it:

```kotlin
mavenLocal {
    content {
        includeGroup("com.example.myproject")
    }
}
```

Ivy repositories take named layouts (`layout("gradle")` by default, `layout("maven")`, `layout("ivy")`) or a `patternLayout` with `[organisation]/[module]/[revision]` tokens, where `setM2compatible(true)` turns dotted groups into path segments:

```kotlin
ivy {
    url = uri("https://repo.example.com/ivy")
    patternLayout {
        artifact("[organisation]/[module]/[revision]/[artifact]-[revision].[ext]")
        ivy("ivy-files/[organisation]/[module]/[revision]/ivy.xml")
        setM2compatible(true)
    }
}
```

Ivy dynamic resolve mode (`resolve.isDynamicMode = true`) prefers an `ivy.xml`'s `revConstraint` over `rev`.

Flat directory repositories synthesize metadata from the presence of a file, so they are the lowest-trust source; real metadata for the same module from another repository takes precedence. Prefer a local Maven or Ivy URL.

## Protocols and Authentication

The URL scheme sets the transport and credential type: `file` (none), `http(s)` and `sftp` (username and password), `s3://` (`AwsCredentials`, or IAM through `authentication { create<AwsImAuthentication>("awsIm") }`), `gcs://` (default application credentials). Header authentication uses `HttpHeaderCredentials`.

Keep credentials out of build files: read them from `gradle.properties` or the environment, and declare them only where a credential is actually required so a build doesn't demand secrets it doesn't need.

A 401, 403 or connection-level credential error is a transport or credential problem; check the URL scheme and credential type before suspecting filters or order.

## More info

- Declaring repositories: `gradle_docs(path="userguide/declaring_repositories.md")`; basics and search order: `gradle_docs(path="userguide/declaring_repositories_basics.md")`
- Content filtering and `exclusiveContent`: `gradle_docs(path="userguide/filtering_repository_content.md")`
- Centralizing repository declarations: `gradle_docs(path="userguide/centralizing_repositories.md")`
- Repository types: `gradle_docs(path="userguide/supported_repository_types.md")`
- Protocols and authentication: `gradle_docs(path="userguide/supported_repository_protocols.md")`
- Repository best practices: `gradle_docs(path="userguide/best_practices_dependencies.md")`
