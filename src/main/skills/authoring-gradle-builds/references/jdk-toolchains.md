# JDK toolchains and Java targets

Three settings get conflated, and each does one thing:

| Setting | Decides |
|---|---|
| `java { toolchain { languageVersion } }` | Which JDK compiles, runs tests and runs other toolchain-aware tasks |
| `options.release` on `JavaCompile` | The bytecode level and the Java API the code may use (`javac --release`) |
| `sourceCompatibility` / `targetCompatibility` | Source and class-file levels only; they don't stop code calling APIs newer than the target |

For a library that must run on an older Java than it builds with, use both a toolchain and `options.release`:

```kotlin
java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(17) // an Int property on CompileOptions, not a java {} setting
}
```

Keep `sourceCompatibility`/`targetCompatibility` only where a plugin or a published contract reads them, and keep them consistent with `options.release`.

## Gotchas

- A project toolchain doesn't change the JVM that runs Gradle. That JVM comes from the Daemon JVM criteria in `gradle/gradle-daemon-jvm.properties`, which the `updateDaemonJvm` task generates (`--jvm-version=17`); regenerate it rather than hand-editing it. Gradle 9 needs JVM 17 or newer to run the daemon, while toolchains can still target older JVMs.
- Kotlin's `jvmTarget` is separate from Java's target. Set it to the same version in the same convention, or the build emits mixed bytecode and can fail later in validation or at runtime. On Kotlin Multiplatform, set JVM options only on JVM compilations, never in `commonMain`. See [Kotlin compiler options](kotlin-compiler-options.md).
- A task that launches its own JVM and isn't toolchain-aware (a code generator, a third-party task) doesn't follow the project toolchain. Set its launcher or executable from `javaToolchains.launcherFor { ... }`, not from an absolute JDK path, which breaks on other machines and CI.
- Toolchain resolution belongs in settings: apply `org.gradle.toolchains.foojay-resolver-convention` (version `1.0.0` at the time of writing) in `settings.gradle.kts`, not a build script. Without a resolver, a missing JDK fails the build instead of downloading.
- A `vendor` constraint narrows what the resolver can find and can make provisioning fail on platforms that distribution doesn't ship for. Add one only when the requirement is real.
- Don't commit `org.gradle.java.installations.paths` with machine-specific paths. From Gradle 9.8 an unresolvable or relative path there or in `org.gradle.java.installations.fromEnv` is only a warning, no longer a failure, so a toolchain Gradle can't find may come from a mistyped path in either.

## More info

- Toolchains, `--release` and compatibility: `gradle_docs(path="userguide/toolchains.md")`
- Toolchain resolver plugins: `gradle_docs(path="userguide/toolchain_plugins.md")`
- Daemon JVM criteria: `gradle_docs(path="userguide/gradle_daemon.md")`
- Java plugin, source sets and annotation processing: `gradle_docs(path="userguide/java_plugin.md")`; `java-library` and `api` versus `implementation`: `gradle_docs(path="userguide/java_library_plugin.md")`
- Running Gradle on a given JVM: `gradle_docs(path="userguide/compatibility.md")`
