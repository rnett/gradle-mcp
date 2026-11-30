# Build scans

Configuring scan publication in the build: the Develocity plugin and its policy. Running a build with a scan, and the `gradle` tool's `invocationArguments.publishScan` option, belong to `using-gradle`. A published scan is an external record of the build that others can open, so publication is the developer's or the organization's decision, written into the build only when they have made it.

```kotlin
// settings.gradle.kts
plugins {
    id("com.gradle.develocity") version "<version>" // the latest release from the Plugin Portal, or the one the build already uses
}

develocity {
    buildScan {
        termsOfUseUrl.set("https://gradle.com/help/legal-terms-of-use")
        termsOfUseAgree.set("yes") // only with the owner's agreement to the terms
        publishing.onlyIf { providers.environmentVariable("CI").isPresent }
    }
}
```

## Gotchas

- The plugin goes in `settings.gradle.kts`, not a project build script.
- With `com.gradle.develocity`, publishing every build is the default. Gate it with `publishing.onlyIf { ... }`: `onlyIf { it.buildResult.failures.isNotEmpty() }` publishes only failed builds, and `onlyIf { false }` publishes only when a run passes `--scan`. `publishAlways()` and `publishOnFailure()` belong to the older `com.gradle.enterprise` plugin and its `gradleEnterprise {}` block; on a build still using that plugin, follow the plugin's migration guide rather than mixing the two.
- Terms of use for scans.gradle.com are accepted with `termsOfUseUrl` and `termsOfUseAgree`. Accepting them on someone's behalf is their call, so commit it only when the owner has agreed, and otherwise leave CI publication off rather than letting a job wait on a prompt.
- Scan metadata can identify projects, branches, paths, coordinates and environment. Keep custom values and tags low-cardinality and free of secrets, tokens and personal data, and don't publish scans of a private build to the public server without the owner's approval.
- In CI, expose the scan URL as a job artifact or annotation with the same visibility as the job log.

## More info

- Develocity Gradle plugin and its DSL: <https://docs.gradle.com/develocity/gradle-plugin/current/>
- Build scans in Gradle: `gradle_docs(path="userguide/build_scans.md")`
