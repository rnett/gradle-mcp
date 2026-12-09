# Troubleshooting Compose rendering in the REPL

## The session won't start on the source set

The REPL runs only JVM source sets. In a Multiplatform project, Android, iOS and JS source sets are rejected, and `commonMain` resolves to whichever JVM compilation includes it first. Start on the JVM target's source set (`jvmMain`, `jvmTest`, `desktopMain`, `desktopTest`); it already includes the code and dependencies inherited from `commonMain`. A "not found" error lists the source sets the project has.

`runComposeUiTest` and `captureToImage()` need the desktop Compose runtime and its Skiko renderer, which Android doesn't have. A composable written for Android only can't be rendered here; one in `commonMain` can, through a JVM target.

## `ClassNotFoundException` for a `androidx.compose.ui.test` class

The UI-test library isn't on the session's classpath. The REPL uses the runtime classpath of the source set you started on, so a `testImplementation` dependency is missing from `main`. Start on `test` (or `jvmTest`/`desktopTest`), or add `org.jetbrains.compose.ui:ui-test-junit4` at the project's Compose version through `additionalDependencies`.

## `NoClassDefFoundError: org/jetbrains/skiko/SkiaLayer`

Skiko, the Compose Desktop renderer, is missing. Projects usually get it from `compose.desktop.currentOs`; if the source set doesn't have it, add the matching `org.jetbrains.compose.desktop:desktop-jvm-<os>-<arch>` artifact at the project's Compose version through `additionalDependencies`.

## The composable renders but no image comes back

Only the last expression's value and what you pass to `responder` come back. `runComposeUiTest { ... }` evaluates to `Unit`, so call `responder.render(...)` inside the block:

```kotlin
runComposeUiTest {
    setContent { MyComposable() }
    responder.render(onRoot().captureToImage())
}
```

## `Unresolved reference: runComposeUiTest`

Import it from `androidx.compose.ui.test` and opt in to `androidx.compose.ui.test.ExperimentalTestApi` through `start`'s `optIn`. Older Compose Desktop versions name it differently, and newer ones also declare one in `androidx.compose.ui.test.v2`; before guessing an import, find which the classpath's Compose declares with a `DECLARATION` search for `runComposeUiTest` in `search_dependency_sources`, on the session's project and source set.

## `The compiler failed on this snippet: java.util.NoSuchElementException: List is empty`

Kotlin 2.2's REPL compiler, which projects older than Kotlin 2.3 run on, crashes on an annotation on a snippet's top-level expression, such as `@OptIn(ExperimentalTestApi::class) runComposeUiTest { ... }`. Pass the opt-in through `start`'s `optIn` instead, or put the annotation on a function the snippet declares and calls.

## `Unresolved reference: responder`

`responder` is injected into every `kotlin_repl` session. If it doesn't resolve, the snippet probably shadowed the name with a declaration of its own; start a fresh session.
