# Troubleshooting Compose rendering in the REPL

## The session won't start on the source set

The REPL runs only JVM source sets. In a Multiplatform project, Android, iOS and JS source sets are rejected, and `commonMain` resolves to whichever JVM compilation includes it first. Start on the JVM target's source set (`jvmMain`, `jvmTest`, `desktopMain`, `desktopTest`); it already includes the code and dependencies inherited from `commonMain`. A "not found" error lists the source sets the project has.

`runSkikoComposeUiTest` and `captureToImage()` need the desktop Compose runtime and its Skiko renderer, which Android doesn't have. A composable written for Android only can't be rendered here; one in `commonMain` can, through a JVM target.

## `ClassNotFoundException` for a `androidx.compose.ui.test` class

The UI-test library isn't on the session's classpath. The REPL uses the runtime classpath of the source set you started on, so a `testImplementation` dependency is missing from `main`. Start on `test` (or `jvmTest`/`desktopTest`), or add `org.jetbrains.compose.ui:ui-test-junit4` at the project's Compose version through `additionalDependencies`.

## `NoClassDefFoundError: org/jetbrains/skiko/SkiaLayer`

Skiko, the Compose Desktop renderer, is missing. Projects usually get it from `compose.desktop.currentOs`; if the source set doesn't have it, add the matching `org.jetbrains.compose.desktop:desktop-jvm-<os>-<arch>` artifact at the project's Compose version through `additionalDependencies`.

## The composable renders but no image comes back

Only the last expression's value and what you pass to `responder` come back. `runSkikoComposeUiTest { ... }` evaluates to `Unit`, so call `responder.render(...)` inside the block:

```kotlin
runSkikoComposeUiTest(size = Size(800f, 600f), density = Density(1f)) {
    setContent { MyComposable() }
    responder.render(captureToImage())
}
```

## `Unresolved reference 'v2'` or `Unresolved reference: runSkikoComposeUiTest`

`runSkikoComposeUiTest` is in `androidx.compose.ui.test` from Compose Multiplatform 1.6, and also in `androidx.compose.ui.test.v2` from 1.11, which deprecates the first one with a warning. Before 1.11 there's no `v2` package: drop that import and `androidx.compose.ui.test.*` provides the call. Before 1.6 there's no `runSkikoComposeUiTest` at all; use `runComposeUiTest`, which takes no size or density, and size the content in a fixed-size box. Opt in to `androidx.compose.ui.test.ExperimentalTestApi` through `start`'s `optIn`. When unsure which the classpath's Compose declares, run a `DECLARATION` search for `runSkikoComposeUiTest` in `search_dependency_sources`, on the session's project and source set.

## `Expected exactly '1' node but found '2' nodes that satisfy: (isRoot)`

A popup, dropdown menu or dialog is open, and each is a root of its own, so `onRoot()` fails. Capture the frame with the block's own `captureToImage()`, and reach each root with `onAllNodes(isRoot())[i]`.

## The render is in the wrong theme

The theme wasn't pinned, so the content followed the operating system's dark or light setting through `isSystemInDarkTheme()`. Wrap the content in the project's theme with dark or light passed explicitly.

## `NoSuchMethodError` for a function an earlier snippet declared

From Kotlin 2.3.20, a later snippet can't use what an earlier snippet declared with a value class, such as `Color`, `Dp` or `Size`, in its signature; the error names the function with a mangled suffix, like `contrast--OWjLjI(long, long)`. `start` works around this by default, so you see it only when the session was started with `valueClassFix` set to `false`, or when `start` reported a compiler plugin failing to load, which takes the fix down with it. Fix or drop the plugin that failed and `start` again with the fix on; if you can't, give a function you'll call again plain parameters (`Float`, `Int`, `Long`) and convert inside it, or declare it in the snippet that calls it.

## `The compiler failed on this snippet: java.util.NoSuchElementException: List is empty`

Kotlin 2.2's REPL compiler, which projects older than Kotlin 2.3 run on, crashes on an annotation on a snippet's top-level expression, such as `@OptIn(ExperimentalTestApi::class) runSkikoComposeUiTest { ... }`. Pass the opt-in through `start`'s `optIn` instead, or put the annotation on a function the snippet declares and calls.

## `Unresolved reference: responder`

`responder` is injected into every `kotlin_repl` session. If it doesn't resolve, the snippet probably shadowed the name with a declaration of its own; start a fresh session.
