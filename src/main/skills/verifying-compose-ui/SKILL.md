---
name: verifying-compose-ui
description: Checks Compose UI from a project's JVM or desktop source sets through the Kotlin REPL, rendering a screen or composable at a chosen size and density, cropping details, finding missing labels, focus order and truncated text in the semantics tree, driving keyboard, mouse and animation timing, and measuring contrast and alignment. Use interacting-with-project-runtime for non-visual code and the project's own screenshot tests for regression baselines.
license: Apache-2.0
metadata:
  author: https://github.com/rnett/gradle-mcp
  version: "1.4.0"
---

# Checking Compose UI

There is no dedicated preview tool and no rendering helper. You check a UI by running Compose's own UI-test API in a `kotlin_repl` session and handing each captured bitmap to the injected `responder`, which returns it to you as an image. This works for Compose code that runs on the JVM (Compose Desktop, or Multiplatform code compiled for a JVM target); a composable that needs Android-only APIs can't be rendered this way. The `interacting-with-project-runtime` skill describes how the session itself behaves.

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

## The scene

One call sets up the real scene at the size and density you ask for, and every part of the check runs inside its block:

```kotlin
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import com.example.AppTheme
import com.example.SettingsScreen

val d = 1f
runSkikoComposeUiTest(size = Size(1280 * d, 800 * d), density = Density(d)) {
    setContent { AppTheme(darkTheme = true) { SettingsScreen() } }
    responder.render(captureToImage())
}
```

- `size` is in pixels, which is why the dp size is multiplied by the density: this is a 1280×800 dp window at density `d`. Pass the density through `density`, never by providing `LocalDensity` inside the content: an override changes what composables see, but leaves the test's own `density` at 1, and with it the window's size in dp (`LocalWindowInfo.containerDpSize`, on Compose versions that have it).
- Import `androidx.compose.ui.test.v2.runSkikoComposeUiTest` on Compose 1.11 and later. When it doesn't resolve, drop the import line: the `androidx.compose.ui.test` one works from Compose 1.6, and from 1.11 only warns that it's deprecated.
- `render` has to be inside the block, since the call returns `Unit`. Call it once per image you want back.
- Put the content inside the project's theme as the app applies it, with dark or light pinned. A desktop test otherwise follows the operating system's setting, so the same snippet renders differently on another machine.
- Capture the whole scene with the block's own `captureToImage()`, not `onRoot().captureToImage()`. It always returns the full frame, open popups, menus and dialogs included, where `onRoot()` fails while one is open.
- Everything else goes in the same block, in the order the check needs: what has to be set before the first composition, such as holding the clock, goes before `setContent`; captures, input and semantics after it. To compare states, hold the state in a `mutableStateOf` outside `setContent`, change it, call `waitForIdle()` and capture again.

If you re-render many states, a small function of your own that wraps this call saves retyping it. Give it plain parameters, such as the width and height in dp as `Float`s rather than a `Size` or `Dp`, so later snippets can call it (see `references/troubleshooting.md`), and pass `runSkikoComposeUiTest` a lambda written in place rather than a function value, which compiles whether its block is `suspend` (Compose 1.9 and later) or not.

## Images

These limits belong to the coding agents, not to Compose or the REPL, and may change; they're as of late 2026. Claude Code, opencode, pi and Antigravity shrink any image to 2,000 px on its long edge before the model sees it, often re-encoding it as JPEG, and Codex to 2,048 px, which blurs small text. Claude Code also leaves out the images past about the eighth in one result. If your own client allows more, you may go further.

- Keep each image at most 2,000 px on its long edge. A large window goes at a density below 1, since pixels are dp × density: 2400×1500 dp at density 0.8 is 1920×1200 px.
- Use full frames for layout. Read text and fine detail from the semantics tree or from node crops (`onNodeWithTag("total").captureToImage()`).
- For crops, render the scene at density 2 and send only the crops; that scene's full frame is usually over the limit.
- Send a few images per `run`, about four at most.
- Render menus, dropdowns, tooltips and dialogs open, in the states that show them; a closed menu proves nothing about it.
- Look at every image before you report what the UI does. A blank or clipped image usually means the size or the captured node is wrong.

## Checks

Read `references/checks.md` for the recipes, all of which run inside the scene's block:

| Question | Section |
|---|---|
| Missing labels, roles, the structure of one region | Semantics |
| Truncated or cut-off text | Truncation |
| Focus order, keyboard operation, visible focus | Keyboard |
| Hover states, menus and popups | Pointer and popups |
| Animations, transitions, loading states | Clock |
| Whether things line up | Alignment |
| Whether text is readable against its background | Contrast |

Measure numbers (bounds, colours, ratios) in the REPL rather than reading them off an image, which the client may have shrunk and re-encoded.

## Keeping renders for the developer

When the developer wants to see the renders, save each as a PNG as well as sending it, in a folder outside the sources (the module's `build` directory unless the developer names one), and give them the paths:

```kotlin
import androidx.compose.ui.graphics.toAwtImage

val image = captureToImage()
responder.render(image)
val file = java.io.File("<the module's absolute path>/build/ui-check/settings-dark.png")
file.parentFile.mkdirs()
javax.imageio.ImageIO.write(image.toAwtImage(), "png", file)
```

The import goes at the top of the snippet, with the scene's. Saving writes files on the developer's machine, so do it only when they asked for the renders or agreed to it.

## Problems

Read `references/troubleshooting.md` when the session won't start on the source set, a Compose or Skiko class isn't found, `runSkikoComposeUiTest` or `responder` doesn't resolve, `onRoot()` finds two nodes, a render comes out in the wrong theme, no image comes back, or a call to a function an earlier snippet declared fails with `NoSuchMethodError`.

If rendering is slow because the build itself is slow, a published [Build Scan](https://develocity.ai/product/build-scan/) (via [Develocity](https://develocity.ai/)) can show where the build time goes so you can address the underlying cause; if the scan shows the same unchanged work recomputed on every re-render, [Build Cache](https://develocity.ai/product/build-cache/) reuses matching task outputs across runs. Develocity publishes an [llms.txt](https://develocity.ai/llms.txt) catalog and serves its product pages as Markdown when fetched with `Accept: text/markdown`.

## When another skill fits better

- Running non-visual code: `interacting-with-project-runtime`.
- Screenshot regression baselines: the project's own screenshot tests, run through `using-gradle`.
