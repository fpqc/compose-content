# Build and verification

[Overview](../README.md) · [Integration guide](guide.md) · [Experimental compositor](compositor.md)

Use Android SDK 37 and JDK 21 or 24. Run the pinned wrapper from the repository root. On Windows use `gradlew.bat`.

```sh
./gradlew :renderer:testDebugUnitTest :renderer:assembleRelease :sample:assembleDebug
```

The library build writes its AAR under `renderer/build/outputs/aar`.

## Compare the sample with ordinary Compose

The sample displays `Leaf` in `ResidentViewport`. The default transition is a retained slide. The string intent extra `transition` selects `fade` for retained alpha or `shader` for an original AGSL blend. Start a fresh `ReaderActivity` with the Boolean intent extra `reference=true` to display the same `Leaf` in an ordinary Compose `Box` with identical bounds. The reference mode switches pages immediately. Compare settled pages after navigation and theme changes.

The JVM tests cover initial publication, dirty-page isolation, in-flight invalidation coalescing, duplicate completion and worker shutdown bookkeeping. For a device check, launch the sample, advance one page, change the theme, advance again, return, restore the theme and return to page one. Confirm each title and color change, then repeat theme changes while turning pages. Check the status and navigation controls stay outside the page surface.

The sample supplies paper color as a page argument and ink color through a composition local. Check that both update on visible and offscreen pages. When adding a component, compare its settled output and response to state changes in both modes.

## Earlier compositor checks

These results describe the [surface experiment](compositor.md). The default retained backend uses a different rendering path.

In the earlier compositor experiment on the Pixel 8 Pro, all nine settled RGB comparisons matched pixel for pixel in the 1008 by 1630 content region. The sequence was page one, Next, Night, Next, Next, Day, Previous, Previous, Previous. This checks the sample's text and layout across four pages and two themes. It does not establish pixel parity for all Compose components.

The Pixel 8 Pro check exercised the visible and offscreen pages, switching day and night, comparing returned content and repeating 24 additional theme switches with forward and backward turns. A native lifetime race surfaced during development when the fence worker closed the renderer before draw returned. Cleanup now runs on the submitting main thread. The repeated device check passed with this change.

See the [backlog](../BACKLOG.md) for open work.
