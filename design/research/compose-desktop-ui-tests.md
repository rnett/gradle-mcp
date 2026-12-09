# Compose desktop UI tests, by version

What Compose Multiplatform's UI-test API offers on the JVM desktop target, and since when, for the `verifying-compose-ui` skill's recipes. Read 2026-12-08 from the `JetBrains/compose-multiplatform-core` source at the tags named, its [CHANGELOG](https://raw.githubusercontent.com/JetBrains/compose-multiplatform/master/CHANGELOG.md) and the "What's new" pages on kotlinlang.org.

## Releases

The latest stable is **1.13.0** (2026-12-01). The lines of the last two years: 1.7 (2024-10), 1.8 (2025-05), 1.9 (2025-09), 1.10 (2026-01), 1.11 (2026-05), 1.12 (2026-08), 1.13 (2026-12) ([releases](https://github.com/JetBrains/compose-multiplatform/releases)). This repository's REPL tests render on 1.9.3, 1.10.3, 1.11.1 and 1.13.0.

## Entry points

- `runComposeUiTest` and `runDesktopComposeUiTest(width, height)` take no density; both run at `Density(1f)`, and the sizes are pixels (1024×768 by default).
- `runSkikoComposeUiTest(size: Size, density: Density, ...)` takes both, since 1.6.0, in `androidx.compose.ui.test`. The size is pixels: it becomes the raster surface, so a scene of W×H dp at density d is `Size(W*d, H*d)`. Its receiver is `SkikoComposeUiTest` ([1.6.0 source](https://raw.githubusercontent.com/JetBrains/compose-multiplatform-core/v1.6.0/compose/ui/ui-test/src/skikoMain/kotlin/androidx/compose/ui/test/ComposeUiTest.skikoMain.kt), lines 62-76).
- **v2.** From 1.11.0 the same three functions also live in `androidx.compose.ui.test.v2`, and the originals are deprecated at `WARNING` level. v2 composes on a `StandardTestDispatcher`, so coroutines launched in composition queue until the clock advances instead of running at once; `waitForIdle()` handles that for ordinary tests ([1.13.0 v2 source](https://raw.githubusercontent.com/JetBrains/compose-multiplatform-core/v1.13.0/compose/ui/ui-test/src/skikoMain/kotlin/androidx/compose/ui/test/v2/ComposeUiTest.skiko.kt), lines 152-174; [What's new in 1.11](https://kotlinlang.org/docs/multiplatform/whats-new-compose-111.html)). On 1.11 and 1.12, input under v2 could need a `waitForIdle()` before it took effect; fixed in 1.13.0 (#3302).
- The block became `suspend` in 1.9.0; before that it's a plain lambda.
- Providing `LocalDensity` inside `setContent` changes the density composables see, but not the test's own `density` or `LocalWindowInfo.containerDpSize`, which keep the run's density ([1.13.0 source](https://raw.githubusercontent.com/JetBrains/compose-multiplatform-core/v1.13.0/compose/ui/ui-test/src/skikoMain/kotlin/androidx/compose/ui/test/ComposeUiTest.skiko.kt)).
- `DeviceConfigurationOverride` (font scale, layout direction, forced size) throws `UnsupportedOperationException` on desktop as of 1.13.0.

## Capturing

- `SkikoComposeUiTest.captureToImage()` snapshots the whole surface, popups and dialogs included; `captureToImage(node)` and `SemanticsNodeInteraction.captureToImage()` crop it to the node's window bounds. All public since 1.6.0 (1.6.0 lines 307-321; 1.13.0 lines 525-544).
- Each `Popup` (so each `DropdownMenu`) and `Dialog` is its own root while open, so `onRoot()` fails with "Expected exactly '1' node but found N"; `onAllNodes(isRoot())[i]` reaches each.
- `performKeyInput`, `performMouseInput` and `performTextInput` work on desktop since 1.2.0; `mainClock.autoAdvance` and `advanceTimeBy` on `runComposeUiTest`'s receivers since 1.6.0.

## Traps

- `isSystemInDarkTheme()` in a desktop test reads the operating system's setting at first composition, through Skiko's `currentSystemTheme`.
- `TextLayoutResult.isLineEllipsized` always returns `false` on desktop from 1.4.0 through 1.12.2 ([compose-multiplatform#3074](https://github.com/JetBrains/compose-multiplatform/issues/3074)); 1.13.0 implements it for end ellipsis only (commit `31956c8`). `hasVisualOverflow` and `SemanticsActions.GetTextLayoutResult` work on desktop throughout.
