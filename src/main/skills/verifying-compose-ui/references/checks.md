# Checks inside the scene

Each recipe runs inside `runSkikoComposeUiTest { ... }` after `setContent`, unless it says otherwise, with `androidx.compose.ui.test.*` imported. Send what you find back as text with `responder.render`, as the recipes do: the block evaluates to `Unit`, so a value it ends on doesn't come back.

## Semantics

The semantics tree is what tests and screen readers see: text, roles, states, actions and bounds. Ask it for what the check needs rather than printing a whole screen's tree, which on a real screen runs past what a client shows in one result.

Clickable nodes that carry no text and no content description, which a screen reader announces only by their role:

```kotlin
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull

responder.render(
    onAllNodes(hasClickAction()).fetchSemanticsNodes()
        .filter { SemanticsProperties.Text !in it.config && SemanticsProperties.ContentDescription !in it.config }
        .joinToString("\n") { "${it.config.getOrNull(SemanticsProperties.Role)} at ${it.boundsInRoot}" }
)
```

One region's subtree, with each node's bounds, text, role and actions: `responder.render(onNodeWithTag("filters").printToString())`, or `onNodeWithText("Save").onParent()` in place of the finder for an element's container. On one node `printToString` prints its whole subtree; on several, such as `onAllNodes(isRoot())`, it prints only the nodes themselves unless you pass `maxDepth = Int.MAX_VALUE`.

The default tree is the merged one, where a button's text belongs to the button: that's what a screen reader announces. Pass `useUnmergedTree = true` to a finder or to `onRoot` to see every text node on its own.

## Truncation

Text cut off with an ellipsis or clipped by its box still has its whole string in semantics, so compare what's visible with the text's length:

```kotlin
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult

val layouts = mutableListOf<TextLayoutResult>()
onNodeWithTag("description").fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
val layout = layouts.single()
responder.render("visible ${layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)} of ${layout.layoutInput.text.length} characters, overflow ${layout.hasVisualOverflow}")
```

`hasVisualOverflow` is `true` when the text didn't fit. Don't rely on `isLineEllipsized`: on desktop it always returns `false` before Compose 1.13.

## Keyboard

Press Tab repeatedly and report which node holds focus after each press; that list is the focus order:

```kotlin
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull

responder.render((1..8).joinToString("\n") { press ->
    onRoot().performKeyInput { pressKey(Key.Tab) }
    val focused = onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()?.config
    "Tab $press: ${focused?.getOrNull(SemanticsProperties.Role)} ${focused?.getOrNull(SemanticsProperties.Text) ?: focused?.getOrNull(SemanticsProperties.ContentDescription)}"
})
```

When focus comes back to the first element, the order has wrapped. Then try the keys the element should answer to on the focused node, `onNode(isFocused()).performKeyInput { pressKey(Key.Spacebar) }` and likewise Enter and the arrows, and check its state changed. Whether focus is visible is a question for an image: capture `onNode(isFocused()).captureToImage()` in a scene at density 2.

## Pointer and popups

Hover with `onNodeWithTag("row").performMouseInput { moveTo(center) }`, then capture. Clicks go through `performClick()` or `performMouseInput { click(center) }`.

While a popup, dropdown menu or dialog is open, each is a root of its own, so `onRoot()` fails. Reach each with `onAllNodes(isRoot())[i]`, and capture the whole frame with the block's own `captureToImage()`.

## Clock

The test owns the clock, and time moves only when the test advances it. To catch an animation partway, stop the clock before the first composition and step it:

```kotlin
runSkikoComposeUiTest(size = Size(800f, 600f), density = Density(1f)) {
    mainClock.autoAdvance = false
    setContent { AppTheme(darkTheme = false) { SettingsScreen() } }
    onNodeWithText("Show details").performClick()
    mainClock.advanceTimeBy(150)
    responder.render(captureToImage())
}
```

While the clock advances on its own, the harness stops infinite animations at their first frame, so an indeterminate progress indicator or any other infinite animation renders as a still frame, and advancing the clock doesn't start it again. That's the harness, not a bug in the UI. To see one move, set `mainClock.autoAdvance = false` before `setContent`, as above, and step it with `advanceTimeBy`.

On Compose 1.11 and 1.12 under the `.v2` entry point, input can need a `waitForIdle()` before it takes effect.

## Alignment

Read alignment from the nodes' bounds, not from an image: `onNodeWithText("Name").fetchSemanticsNode().boundsInRoot.left` for each element that should share a left edge, or `right` for numbers aligned to the right. Bounds are in pixels of the scene.

## Contrast

Compute the WCAG contrast ratio in the REPL:

```kotlin
// From relative luminances, which `Color.luminance()` (androidx.compose.ui.graphics) gives.
fun contrast(a: Float, b: Float): Double = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
```

It takes luminances rather than `Color`s so later snippets can call it: see "`NoSuchMethodError` for a function an earlier snippet declared" in `troubleshooting.md`.

When the colours are known, use them: `contrast(scheme.onSurface.luminance(), scheme.surface.luminance())`. Otherwise measure a node crop from a scene at density 2, where each stroke is twice as wide and anti-aliasing leaves more of it at its full colour than at density 1:

```kotlin
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap

val pixels = onNodeWithText("Notify me").captureToImage().toPixelMap()
val luminances = (0 until pixels.width).flatMap { x -> (0 until pixels.height).map { y -> pixels[x, y].luminance() } }
responder.render("contrast ${contrast(luminances.max(), luminances.min())}")
```

Never judge contrast from an image you were shown, which the client may have shrunk and re-encoded. WCAG AA asks for 4.5:1 for normal text and 3:1 for large text and for controls.
