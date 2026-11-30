# Kotlin Compiler Options

The `compilerOptions` DSL is documented at https://kotlinlang.org/docs/gradle-compiler-options.html; Java toolchains at `gradle_docs(path="userguide/toolchains.md")` and [JDK Toolchains](jdk-toolchains.md). What follows is where builds go wrong.

## Typed options, not `kotlinOptions`

```kotlin
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        languageVersion.set(KotlinVersion.KOTLIN_2_0) // the project's supported baseline, not the compiler's version
        apiVersion.set(KotlinVersion.KOTLIN_2_0)
        freeCompilerArgs.add("-opt-in=kotlin.RequiresOptIn")
    }
}
```

The legacy `kotlinOptions` block is deprecated with an error in current Kotlin Gradle Plugin versions; don't write new uses, and migrate an existing one when you upgrade the plugin. Use a typed property wherever one exists, and `freeCompilerArgs` only for flags without one: `allWarningsAsErrors.set(true)` rather than `-Werror`, `-opt-in=` rather than the old `-Xopt-in=`. The project-level `kotlin { compilerOptions { } }` block needs Kotlin 1.9 or later; on 1.8, configure `compilerOptions` on the compile tasks:

```kotlin
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask<*>>().configureEach {
    compilerOptions { allWarningsAsErrors.set(true) }
}
```

## `jvmTarget` and the Java toolchain

`jvmTarget` sets Kotlin's bytecode level; `sourceCompatibility`, `targetCompatibility` and `options.release` are Java's. Setting them independently produces mixed class-file versions, which fail at runtime or in validation with a class-file-version error. Derive both from one value, normally the toolchain:

```kotlin
java { toolchain { languageVersion.set(JavaLanguageVersion.of(17)) } }
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
```

When a convention plugin computes the Java version, map that single value to both rather than repeating literals across subprojects.

## Language and API version

`languageVersion` fixes the syntax and semantics the compiler accepts, `apiVersion` the standard-library API the code may call. Keep both at the baseline the project supports and raise them as a deliberate compatibility change: a library compiled by a newer compiler keeps its consumers' floor only while these stay put. Copying the plugin version into them silently raises that floor.

## Opt-ins and warnings

Prefer `@OptIn(...)` in source when a few declarations use an experimental API; a compiler-wide `-opt-in=` applies to the whole compilation, so scope it to the source set that needs it. Turn on `allWarningsAsErrors` only where the project owns the warning set, and not on generated code or migration shims.

## Multiplatform

`jvmTarget` and other JVM options belong on JVM targets or compilations (`kotlin { jvm { compilerOptions { ... } } }`), never in `commonMain` or on Native and JS targets. A common source set's `languageSettings { optIn(...) }` is not interchangeable with a target's `compilerOptions`. Test compilations can inherit or override production options, so check both when changing a shared convention. The target DSL changes between Kotlin versions; check the project's Kotlin version's docs before copying a target-level snippet.
