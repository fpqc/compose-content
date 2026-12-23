# Experimental compositor

[Overview](../README.md) · [Retained pages](guide.md) · [Testing](testing.md)

This alternate backend presents hardware buffers through Android surfaces. It requires Android 15 or later and hardware acceleration.

## Why explore SurfaceControl?

RetainedPager avoids laying out the page again during a slide. The app still submits a window frame to move it. With prepared page buffers, a single `SurfaceControl` transaction can reposition the whole strip, including both sides of a page boundary. The app can leave the page pixels and the rest of the window alone.

That makes the strip interesting for rapid paging through already prepared content. In a clock-matched animation test in [TurnLab](https://github.com/fpqc/doxa/blob/Doxa/turnlab/README.md), Doxa’s Android page-turn benchmark, the strip showed motion **9.13 ms earlier** than the View control, about one refresh at 120 Hz. The timing trace also showed more long gaps between compositor targets. Earlier movement alone doesn’t establish smoother scrolling.

### TurnLab measurements

| Architecture | Instant turn | Animated first movement |
| :--- | ---: | ---: |
| Stock Compose Pager | 45.46 ms | 58.18 ms |
| RetainedPager | 40.90 ms | 39.19 ms |
| Traditional View | 39.83 ms | 44.10 ms |
| **Compositor strip** | **25.17 ms** | **34.97 ms** |

These are median times from a timer command to the first displayed change on a Pixel 8 Pro at 120 Hz. Animated turns lasted 400 ms. The rows follow the [architecture diagram](motion.svg) from layout down to the compositor. The two experiments used different workloads, so compare across them only approximately.

- [Pager and retained layers](https://github.com/fpqc/doxa/blob/a1f6fc2e911521191c346eae31f2e8a8c7e3c39c/turnlab/retained.md#final-results) used six commands per condition. Retaining layers reduced median UI-thread CPU time through the first changed submission for instant turns from 15.14 ms to 3.76 ms. Animation timing also differed between the two paths.
- [View and compositor strip](https://github.com/fpqc/doxa/blob/9e2c28cf4b029c85f7fb8efe2ba237b8295befac/turnlab/viewport.md#command-to-first-display) used 24 instant and 12 animated commands per row. The strip moved four frozen pages after removing their Compose trees. The View and strip used the same animation clock.

**The open question** is whether the strip can keep that advantage while updating live pages, recycling buffers during long flings, and keeping selection and accessibility aligned with the visible text. The library keeps compositions alive for updates. These lab numbers do not measure its live performance or physical touch latency.

## Choose an entry point

| Entry point | Use |
| --- | --- |
| `ResidentMotion(Backend.ExperimentalCompositor)` with `ResidentViewport` | Current page and adjacent pages |
| `ExperimentalCompositorViewport` | All pages in a small document |
| `ResidentMotion` with a `Transition.Shader` | Automatically selects this backend for custom buffer rendering |

`Transition.Stack` requires the retained backend.

## Resident pages

For long documents on API 35+, pass the current page, positive page count and a remembered ResidentMotion. Supply an opaque, full-size page composable. The host keeps three positional slots. A page retains its slot while it stays adjacent, and replacing a page key disposes its composition. The app is responsible for loading document data, translating logical destinations and cancelling obsolete commands.

The `SurfaceView` contains the native strip under the app window. Its transparent backing frame lets controls drawn over the viewport remain visible. Only the centered `ComposeView` receives touch events and exposes its descendants to accessibility. Place gestures inside the page function. Use a stationary rectangular viewport. Input and semantics track the committed page during movement.

Use `dragBy` with physical pixels and target with horizontal pixels per second, then `animateTo` on the main thread. Positive screen velocity means rightward movement. A successful animation ends at a submitted surface position. Commit that logical page immediately. An unprepared destination returns false, so the owner can select it directly and wait for new buffers. A newer gesture or a detached host cancels a pending animation. Call reset to abandon a drag. This API supports adjacent snaps, without a continuous multi-page fling or a physical display acknowledgement.

## All-pages viewport

Call `goTo` on the main thread. A duration of zero moves immediately. A newer command replaces the current animation at its latest submitted position. Invalid destinations and commands before readiness return false. A successful return means accepted. Settlement means submitted, without waiting for a physical display fence.

* `ExperimentalCompositorViewport` eagerly prepares every supplied page. Pass a small resident set. At 1008 by 2244 four RGBA buffers alone take about 34.5 MiB. Replacement can temporarily require another buffer per changing page. Long books need a separate residency and eviction policy.
* Use a stationary, untransformed rectangle. Child surfaces sit above the window in that rectangle. Compose sibling clipping, rotation, rounded corners, popovers in the same window and arbitrary z-order are not reproduced. Keep controls outside it.
* The page exports pixels. It does not forward taps, focus, text selection or accessibility semantics to the translated page. Staging descendants are excluded from accessibility. Expose controls and an accessible content alternative separately. Embedded platform surfaces and continuously animated content are outside the tested use case.
* Page rendering requires supported GPU and compositor buffers. There is no software fallback. The host is responsible for recovery.

## Buffer ownership

[SurfaceStrip](../renderer/src/main/kotlin/io/github/fpqc/composecontent/SurfaceStrip.kt) records dirty page trees into RenderNodes and asks `HardwareBufferRenderer` for immutable pixels. A worker waits for completion. The submitting thread closes the renderer, then replaces that page's buffer. [PageWork](../renderer/src/main/kotlin/io/github/fpqc/composecontent/PageWork.kt) keeps one render in flight per page and remembers newer invalidations. First publication waits for the full set. Later changes publish per page, so multi-page updates are not atomic.

The strip is clipped to a rectangular viewport. Each child stays at its assigned horizontal position. Moving an unchanged strip sets one `SurfaceControl` position. A timed turn uses the main thread's `Choreographer` and FastOutSlowIn. Intermediate offsets are plain integers. The controller publishes settled page changes through Compose state. App code observing those changes can still cause work at settlement.

## Transitions and deadlines

Choose a Transition when creating ResidentMotion. Slide moves the parent once per update. Fade stacks opaque pages and changes the incoming layer alpha. Neither path draws intermediate page pixels. `Shader.draw` records into a `RenderNode` with borrowed hardware bitmaps. Do not retain, mutate or recycle these inputs. The host supplies signed progress or physical deltas and calls release with horizontal pixels per second. Commit the returned page. Gesture recognition belongs to the host.

Shader drags coalesce at `Choreographer` ticks. A three-slot queue leases one buffer per submission. The GPU writes only to its leased slot. A worker waits on the render fence, then the main thread publishes the complete result if its epoch, sequence and deadline are still valid. After submission the slot stays leased until `SurfaceControl` releases it and the release fence signals. Cancellation invalidates pending tickets. Closing drops local handles while Android keeps its own references to submitted buffers.

The budget is one refresh period from the scheduled vsync through GPU completion and main-thread dispatch. This deadline includes scheduling overhead and cannot isolate GPU time. Late results leave the previous frame visible. Three consecutive misses or exhausted slots trip the failure callback. Fence errors, allocation failures and invalid surface transactions also report failure. Supply an onFailure handler that removes the failed host and renders the normal content. The callback is latched once per motion controller. Transaction submission does not prove presentation.
