# Compose Content

An experimental Android renderer for a small set of prepared pages. Write a page as a normal Compose function. The default RetainedPager moves keyed Compose graphics layers within the app window. Page content can still recompose and refresh independently.

## Compatibility principle

The same page composable should work in an ordinary Compose layout and in ContentViewport without edits. Keep renderer-specific code at the viewport boundary. Both paths use the app's upstream Jetpack Compose dependencies. When adding support for a component, compare its settled output and response to state changes in both paths. Check the [backend details](#retained-pages) before relying on interaction or accessibility behavior.

~~~kotlin
import io.github.fpqc.composecontent.ContentViewport
import io.github.fpqc.composecontent.rememberContentState

@Composable
fun Reader(pages: List<String>) {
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
        BasicText(
            text = "Next page",
            modifier = Modifier.clickable(enabled = state.isReady) {
                state.goTo(state.currentPage + 1, durationMillis = 400)
            }.padding(16.dp),
        )
    }
}
~~~

Supply a nonempty list and a bounded viewport. The [sample reader](sample/src/main/kotlin/io/github/fpqc/composecontent/sample/ReaderActivity.kt) is a complete example. It uses the same composable page function for four pages, passes paper color as an argument, and reads ink color from a CompositionLocal supplied above the viewport. Switch to Night and turn a page to check both current and offscreen content.

## Build

Use Android SDK 37 and JDK 21 or 24. This is an independent Gradle project with a pinned wrapper. The sample and library target devices running Android 15 (API 35) or later with hardware acceleration.

~~~sh
./gradlew :renderer:testDebugUnitTest :renderer:assembleRelease :sample:assembleDebug
~~~

Use gradlew.bat on Windows. The AAR is under renderer/build/outputs/aar. For local use depend on project(":renderer") as the sample does so Gradle resolves Compose dependencies. The AAR alone does not bundle them. There is no published artifact.

## Retained pages

[RetainedPager](renderer/src/main/kotlin/io/github/fpqc/composecontent/RetainedPager.kt) keeps ordinary page composables in the caller’s tree. Each page has a graphics layer inside a draw modifier. A slide changes a plain offset and invalidates drawing. No per-tick page composition, measurement or placement is requested. Compose and Android manage display lists and window submission. Page content can still invalidate independently.

Use ContentViewport for a small document. It keeps every page composed and accepts arbitrary goTo destinations. Call goTo on the main thread after isReady. The return value indicates acceptance. A new command interrupts the previous one. Effects on offscreen pages stay active.

For long documents use ResidentViewport with a remembered ResidentMotion. The caller owns currentPage. Commit the destination after animateTo succeeds. A distant jump returns false so the caller can select it directly. The current page and available adjacent pages retain identity by index. Hoist any state that should survive eviction. During movement input and semantics belong to the committed page. Overview uses the same layers and StripProjection geometry. The host handles overview gestures.

Slide is the default. Fade overlays the incoming page. For a curl, choose Transition.Stack and read motion.pageOffset(index), motion.backward and motion.dragging inside a graphicsLayer block to drive a RenderEffect. The lower numbered page draws on top. The framework owns GPU synchronization. Slide and Stack use opaque full-size pages in a bounded viewport. The module still targets API 35+. Neither a completed animation nor a ready page is a physical display acknowledgement.

## Experimental compositor

Use ResidentMotion(Backend.ExperimentalCompositor) for a surface slide or ExperimentalCompositorViewport for the all-pages variant. Existing Transition.Shader callers select the compositor automatically. Stack requires the retained backend. The following buffer details and restrictions apply to the experimental backend.

[SurfaceStrip](renderer/src/main/kotlin/io/github/fpqc/composecontent/SurfaceStrip.kt) records dirty page trees into RenderNodes and asks HardwareBufferRenderer for immutable pixels. A worker waits for completion. The submitting thread closes the renderer, then replaces that page's buffer. [PageWork](renderer/src/main/kotlin/io/github/fpqc/composecontent/PageWork.kt) keeps one render in flight per page and remembers newer invalidations. First publication waits for the full set. Later changes publish per page, so multi-page updates are not atomic.

The strip is clipped to a rectangular viewport. Each child stays at its assigned horizontal position. Moving an unchanged strip sets one SurfaceControl position. A timed turn uses the main thread's Choreographer and FastOutSlowIn. Intermediate offsets are plain integers. The controller publishes settled page changes through Compose state. App code observing those changes can still cause work at settlement.

Call goTo on the main thread. A duration of zero moves immediately. A newer command replaces the current animation at its latest submitted position. Invalid destinations and commands before readiness return false. A successful return means accepted. Settlement means submitted, without waiting for a physical display fence.

## Experimental compositor boundaries

* ExperimentalCompositorViewport eagerly prepares every supplied page. Pass a small resident set. At 1008 by 2244 four RGBA buffers alone take about 34.5 MiB. Replacement can temporarily require another buffer per changing page. Long books need a separate residency and eviction policy.
* Use a stationary, untransformed rectangle. Child surfaces sit above the window in that rectangle. Compose sibling clipping, rotation, rounded corners, popovers in the same window and arbitrary z-order are not reproduced. Keep controls outside it.
* The page exports pixels. It does not forward taps, focus, text selection or accessibility semantics to the translated page. Staging descendants are excluded from accessibility. Expose controls and an accessible content alternative separately. Embedded platform surfaces and continuously animated content are outside the tested use case.
* Page rendering requires supported GPU and compositor buffers. There is no software fallback. This is an experiment, not a production reader.
* The motion benchmark in TurnLab used frozen pages with the staging trees removed. This library deliberately retains the compositions for updates. The benchmark does not establish performance for arbitrary live composables.

## Verification

The sample displays `Leaf` in `ResidentViewport`. The default transition is a retained slide. The string intent extra `transition` selects `fade` for retained alpha or `shader` for an original AGSL blend. Start a fresh `ReaderActivity` with the Boolean intent extra `reference=true` to display the same `Leaf` in an ordinary Compose `Box` with identical bounds. The reference mode switches pages immediately. Compare settled pages after navigation and theme changes.

In the earlier compositor experiment on the Pixel 8 Pro, all nine settled RGB comparisons matched pixel for pixel in the 1008 by 1630 content region. The sequence was page one, Next, Night, Next, Next, Day, Previous, Previous, Previous. This checks the sample's text and layout across four pages and two themes. It does not establish pixel parity for all Compose components.

The JVM tests cover initial publication, dirty-page isolation, in-flight invalidation coalescing, duplicate completion and worker shutdown bookkeeping. For a device check, launch the sample, advance one page, change the theme, advance again, return, restore the theme and return to page one. Confirm each title and color change, then repeat theme changes while turning pages. Check the status and navigation controls stay outside the page surface.

The Pixel 8 Pro check exercised the visible and offscreen pages, switching day and night, comparing returned content and repeating 24 additional theme switches with forward and backward turns. A native lifetime race surfaced during development when the fence worker closed the renderer before draw returned. Cleanup now runs on the submitting main thread. The repeated device check passed with this change.

See the [backlog](BACKLOG.md) for open work.

## License

Compose Content is licensed under the [Apache License, Version 2.0](LICENSE), the same license used by [AndroidX](https://android.googlesource.com/platform/frameworks/support/+/androidx-main/LICENSE.txt). The renderer grew out of Doxa's TurnLab. The Android implementation uses platform and AndroidX APIs and contains no vendored AndroidX source.

## Experimental ResidentViewport

For long documents on API 35+, pass the current page, positive page count and a remembered ResidentMotion. Supply an opaque, full-size page composable. The host keeps three positional slots. A page retains its slot while it stays adjacent, and replacing a page key disposes its composition. The app is responsible for loading document data, translating logical destinations and cancelling obsolete commands.

The SurfaceView contains the native strip under the app window. Its transparent backing frame lets controls drawn over the viewport remain visible. Only the centered ComposeView receives touch events and exposes its descendants to accessibility. Place gestures inside the page function. As with ContentViewport, the host needs a stationary rectangular viewport. Input and semantics track the committed page during movement.

Use dragBy with physical pixels and target with horizontal pixels per second, then animateTo on the main thread. Positive screen velocity means rightward movement. A successful animation ends at a submitted surface position. Commit that logical page immediately. An unprepared destination returns false, so the owner can select it directly and wait for new buffers. A newer gesture or a detached host cancels a pending animation. Call reset to abandon a drag. This API supports adjacent snaps, without a continuous multi-page fling or a physical display acknowledgement.

## Experimental compositor transitions

Choose a Transition when creating ResidentMotion. Slide moves the parent once per update. Fade stacks opaque pages and changes the incoming layer alpha. Neither path draws intermediate page pixels. Shader.draw records into a RenderNode with borrowed hardware bitmaps. Do not retain, mutate or recycle these inputs. The host supplies signed progress or physical deltas and calls release with horizontal pixels per second. Commit the returned page. Gesture recognition belongs to the host.

Shader drags coalesce at Choreographer ticks. A three-slot queue leases one buffer per submission. The GPU writes only to its leased slot. A worker waits on the render fence, then the main thread publishes the complete result if its epoch, sequence and deadline are still valid. After submission the slot stays leased until SurfaceControl releases it and the release fence signals. Cancellation invalidates pending tickets. Closing drops local handles while Android keeps its own references to submitted buffers.

The budget is one refresh period from the scheduled vsync through GPU completion and main-thread dispatch. This is an end-to-end deadline check, not GPU timestamp instrumentation. Late results leave the previous frame visible. Three consecutive misses or exhausted slots trip the failure callback. Fence errors, allocation failures and invalid surface transactions also report failure. Supply an onFailure handler that removes the failed host and renders the normal content. The callback is latched once per motion controller. Transaction submission does not prove presentation.
