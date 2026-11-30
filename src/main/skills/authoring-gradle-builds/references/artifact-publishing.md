# Artifact Publishing

Publishing JVM libraries with `maven-publish` and `signing`, to Maven Central through the Central Publisher Portal. Publishing a Gradle plugin is in [Plugin Development](plugin-development.md). The Gradle side is documented in `gradle_docs(path="userguide/publishing_maven.md")`, `gradle_docs(path="userguide/publishing_signing.md")` and `gradle_docs(path="userguide/publishing_customization.md")`.

- [A complete publication](#a-complete-publication)
- [Shaping what is published](#shaping-what-is-published)
- [Signing](#signing)
- [Maven Central through the Central Portal](#maven-central-through-the-central-portal)
- [Checking before release](#checking-before-release)

## A complete publication

```kotlin
plugins {
    `java-library`
    `maven-publish`
    signing
}

java {
    withSourcesJar()
    withJavadocJar()
}

publishing {
    publications {
        register<MavenPublication>("mavenJava") {
            from(components["java"])
            pom {
                name.set("Library")
                description.set("What the library is for.")
                url.set("https://github.com/example/library")
                licenses {
                    license {
                        name.set("The Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                    }
                }
                developers {
                    developer {
                        id.set("maintainer")
                        name.set("Maintainer Name")
                    }
                }
                scm {
                    connection.set("scm:git:https://github.com/example/library.git")
                    url.set("https://github.com/example/library")
                }
            }
        }
    }
}
```

- `withSourcesJar()` and `withJavadocJar()` add the variants to the component; hand-registered `sourcesJar` tasks duplicate them.
- Coordinates come from the project's `group`, `name` and `version` (or the existing convention plugin); setting them again in the publication creates a second source that drifts.
- Maven Central rejects a POM without `name`, `description`, `url`, a license, a developer and `scm`, so fill them with real values, not placeholders.
- Publishing from a component also writes Gradle Module Metadata (`.module`), which carries variants and capabilities Gradle consumers need and Maven consumers ignore. Don't suppress it.
- Gradle 9.0 removed the eager publication APIs; configure publications lazily, as above.
- `maven-publish` doesn't publish checksum files (`.sha1`, `.md5`) for signature files (`.asc`, `.sig`).

## Shaping what is published

Variants are changed on the component, not on the publication. The Java plugins' components are `AdhocComponentWithVariants`:

- `addVariantsFromConfiguration(configuration) { mapToMavenScope("runtime") }` adds a consumable configuration's variant, which is how a feature variant ([Configurations and Variants](configurations-and-variants.md)) gets published; `mapToOptional()` marks its dependencies optional in the POM.
- `withVariantsFromConfiguration(configuration) { skip() }` changes or drops a variant already added; it never adds one.

```kotlin
(components["java"] as AdhocComponentWithVariants)
    .withVariantsFromConfiguration(configurations["sourcesElements"]) { skip() }
```

`artifact(...)` on a publication attaches a file that neither the POM nor the module metadata references, so consumers can't discover it through resolution; when they need to, add a variant instead. For a component that isn't a Java one, get the factory from `extensions.getByType<PublishingExtension>().softwareComponentFactory` (Gradle 9.2 and later; inject `SoftwareComponentFactory` on older Gradle), create it with `adhoc("name")`, add it with `components.add(...)`, attach variants, and publish `from(components["name"])`.

## Signing

Central requires signatures, but a developer without the release key should still be able to run `publishToMavenLocal`. Sign when the key is present:

```kotlin
val signingKey = providers.gradleProperty("signingKey")
val signingPassword = providers.gradleProperty("signingPassword")

signing {
    if (signingKey.isPresent && signingPassword.isPresent) {
        useInMemoryPgpKeys(signingKey.get(), signingPassword.get())
        sign(publishing.publications["mavenJava"])
    }
}
```

The key and password come from the user's `~/.gradle/gradle.properties` or from CI secrets as `ORG_GRADLE_PROJECT_signingKey` and `ORG_GRADLE_PROJECT_signingPassword`, never from a committed file, and nothing prints them. The condition protects local builds only; the release job has to fail when the key is missing rather than upload unsigned artifacts. `useGpgCmd()` needs a `gpg` executable on every machine that runs it, which CI usually lacks.

## Maven Central through the Central Portal

The old OSSRH service (`oss.sonatype.org`, `s01.oss.sonatype.org`) is shut down, and its credentials no longer work. Sonatype has no first-party Gradle plugin for the Portal. With plain `maven-publish`, upload to the Portal's OSSRH-compatible staging endpoint, authenticated with a Portal user token:

```kotlin
publishing {
    repositories {
        maven {
            name = "centralPortal"
            url = uri("https://ossrh-staging-api.central.sonatype.com/service/local/staging/deploy/maven2/")
            credentials(PasswordCredentials::class)  // reads centralPortalUsername and centralPortalPassword lazily
        }
    }
}
```

`maven-publish` only sends the upload, so the deployment then has to be handed to the Portal through the staging API's manual endpoint, from CI. A community plugin such as `io.github.gradle-nexus.publish-plugin`, which Sonatype lists as tested with this endpoint, can automate that step; it is an option, not a requirement. The endpoint and the handoff are documented at https://central.sonatype.org/publish/publish-portal-ossrh-staging-api, the plugin options at https://central.sonatype.org/publish/publish-portal-gradle.

## Checking before release

Before supplying Portal credentials, have `using-gradle` run `publishToMavenLocal` and inspect what it wrote: the coordinates, the POM fields, the `.module` file, the sources and Javadoc JARs, and the signatures. Run the real publication only from the release environment that holds the key and the token, and make the CI step fail when the Portal rejects or drops the deployment.
