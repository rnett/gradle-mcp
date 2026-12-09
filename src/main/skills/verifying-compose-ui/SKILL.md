---
name: verifying-compose-ui
description: Renders Compose UI from a project's JVM or desktop source sets to images through the Kotlin REPL, to see how a composable looks, compare states or themes, or check a visual change. Use interacting-with-project-runtime for non-visual code and the project's own screenshot tests for regression baselines.
license: Apache-2.0
metadata:
  author: https://github.com/rnett/gradle-mcp
  version: "1.3.1"
---

# Rendering Compose UI to images

There is no dedicated preview tool and no rendering helper. You render a composable by running Compose's own UI-test API in a `kotlin_repl` session and handing the captured bitmap to the injected `responder`, which returns it to you as an image. This works for Compose code that runs on the JVM (Compose Desktop, or Multiplatform code compiled for a JVM target); a composable that needs Android-only APIs can't be rendered this way. The `interacting-with-project-runtime` skill describes how the session itself behaves.

## Starting the session

Start on a JVM source set whose runtime classpath has the Compose UI-test library: in a Compose Desktop build that's `compose.desktop.uiTestJUnit4` (`org.jetbrains.compose.ui:ui-test-junit4`), usually on `test` or `jvmTest`/`desktopTest`. In Multiplatform, name the JVM target's source set rather than `commonMain`. If the library is only on another source set, add it through `additionalDependencies` at the project's Compose version. Opt in to the UI-test API here rather than with `@OptIn` on the call in a snippet: Kotlin 2.2's REPL compiler crashes on an annotation on a snippet's top-level expression.

```json
{
  "command": "start",
  "projectPath": ":ui",
  "sourceSet": "jvmTest",
  "additionalDependencies": ["org.jetbrains.compose.ui:ui-test-junit4:<the project's Compose version>"],
  "optIn": ["androidx.compose.ui.test.ExperimentalTestApi"]
}
```

`start` returns the session's ID. Pass it as `sessionId` with every `run` below, and with `start` again after you change the UI code, which picks up the change and keeps the ID.

## Rendering

Send this with `run`; it's the flow the server's own integration test runs:

```kotlin
import androidx.compose.ui.test.*
import com.example.App

runComposeUiTest {
    setContent {
        App()
    }
    responder.render(onRoot().captureToImage())
}
```

The `render` call has to be inside the block: `runComposeUiTest` returns `Unit`, so the bitmap is lost unless you send it. Call `render` once per image you want back.

- To size the output, wrap the content in a sized container (`Box(Modifier.size(400.dp, 300.dp)) { ... }`); `onRoot()` captures the whole content.
- To capture one element, give it `Modifier.testTag("x")` and capture `onNodeWithTag("x")`.
- To show a theme or variant, wrap the content in the project's theme composable with the parameters you want.
- To compare states, hold the state in a `mutableStateOf` outside `setContent`, change it, call `waitForIdle()`, and capture again. Clicks and input go through the usual test API (`onNodeWithText("Save").performClick()`) before the capture.

Look at the image you get back before reporting what the UI does; a blank or clipped image usually means the size or the captured node is wrong.

## Problems

Read `references/troubleshooting.md` when the session won't start on the source set, a Compose or Skiko class isn't found, `runComposeUiTest` or `responder` doesn't resolve, or no image comes back.

If rendering is slow because the build itself is slow, a published [Build Scan](https://develocity.ai/product/build-scan/) (via [Develocity](https://develocity.ai/)) can show where the build time goes so you can address the underlying cause; if the scan shows the same unchanged work recomputed on every re-render, [Build Cache](https://develocity.ai/product/build-cache/) reuses matching task outputs across runs. Develocity publishes an [llms.txt](https://develocity.ai/llms.txt) catalog and serves its product pages as Markdown when fetched with `Accept: text/markdown`.

## When another skill fits better

- Running non-visual code: `interacting-with-project-runtime`.
- Screenshot regression baselines: the project's own screenshot tests, run through `using-gradle`.
