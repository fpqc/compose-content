# Using Compose Content

[Overview](../README.md) · [Sample reader](../sample/src/main/kotlin/io/github/fpqc/composecontent/sample/ReaderActivity.kt)

Include the `renderer` directory as a local Gradle module and add `implementation(project(":renderer"))` to your app. The [sample build](../sample/build.gradle.kts) shows the dependency. The standalone AAR does not bundle Compose dependencies.

Use a bounded viewport, a nonempty document, and opaque pages that fill the viewport. Keep toolbars and navigation controls outside the page composable. The same page should render in an ordinary Compose layout without edits.

## Long documents

Your app owns the current index, document loading, and navigation. This example keeps the page content independent of the turn controls.

```kotlin
import io.github.fpqc.composecontent.ResidentMotion
import io.github.fpqc.composecontent.ResidentViewport

@Composable
fun Reader(pageCount: Int, page: @Composable (Int) -> Unit) {
    require(pageCount > 0)
    var current by remember(pageCount) { mutableIntStateOf(0) }
    val motion = remember { ResidentMotion() }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        ResidentViewport(current, pageCount, motion, Modifier.weight(1f).fillMaxWidth()) {
            page(it)
        }
        BasicText("Next", Modifier.clickable(enabled = current < pageCount - 1) {
            val target = current + 1
            scope.launch {
                if (motion.animateTo(target, 400)) current = target
            }
        })
    }
}
```

The [complete sample](../sample/src/main/kotlin/io/github/fpqc/composecontent/sample/ReaderActivity.kt) includes the Compose and coroutine imports, previous-page navigation, and a theme supplied through a composition local.

- **Identity.** Pages are keyed by index. A page keeps its composition while it stays in the resident set. Hoist state that must survive eviction.
- **Navigation.** Run motion commands on the main thread. Commit the destination after a successful animation. A distant jump returns `false`. For a valid distant destination, set the current index directly so Compose can create the new pages. Cancel obsolete commands when the document changes.
- **Gestures.** The host recognizes gestures. Send physical horizontal pixels to `dragBy` or signed page progress to `progress`. Positive progress advances the document. Call `release(velocityPixelsPerSecond, millis)` and commit the returned index if present. Positive physical velocity points right. Use `reset()` to abandon a drag. Settlement snaps to an adjacent page or back to the current page.
- **Input and overview.** Touch and accessibility semantics follow the committed page during a turn. Overview reuses the same layers. The host handles overview gestures and can use [StripProjection](../renderer/src/main/kotlin/io/github/fpqc/composecontent/StripProjection.kt) to map coordinates.

## Short documents

`ContentViewport` keeps every page composed, including offscreen effects. It can animate directly between any two indices.

```kotlin
import io.github.fpqc.composecontent.ContentViewport
import io.github.fpqc.composecontent.rememberContentState

@Composable
fun ShortReader(pages: List<String>) {
    require(pages.isNotEmpty())
    val state = rememberContentState()
    Column(Modifier.fillMaxSize()) {
        ContentViewport(
            pageCount = pages.size,
            state = state,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { index ->
            Box(Modifier.fillMaxSize().background(Color.White).padding(24.dp)) {
                BasicText(pages[index])
            }
        }
        BasicText("Next", Modifier.clickable(
            enabled = state.isReady && state.currentPage < pages.lastIndex
        ) {
            state.goTo(state.currentPage + 1, durationMillis = 400)
        })
    }
}
```

Call `goTo` on the main thread. A new command interrupts the previous animation. The method returns `false` before readiness or for an invalid index. A return value of `true` means the command was accepted. Neither readiness nor animation completion confirms physical presentation.

## Retained transitions

[RetainedPager](../renderer/src/main/kotlin/io/github/fpqc/composecontent/RetainedPager.kt) keeps pages in the caller’s Compose tree. Compose and Android manage display lists, GPU synchronization, and window submission. Choose a transition when creating `ResidentMotion`.

| Transition | Behavior |
| --- | --- |
| `Transition.Slide` | The default. Changes an offset and invalidates drawing without requesting page composition, measurement, or placement on every tick. |
| `Transition.Fade` | Overlays the incoming page and animates its opacity. |
| `Transition.Stack` | Aligns both pages at the origin with the lower index on top. Supply your own curl or other effect. |

For a custom curl, read `motion.pageOffset(index)`, `motion.backward`, and `motion.dragging` in the page’s `graphicsLayer` block to drive a `RenderEffect`. The framework handles synchronization. Choosing `Transition.Shader` selects the [experimental compositor](compositor.md) instead.
