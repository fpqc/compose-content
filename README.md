# Compose Content

An experimental Android library for turning pages written in Jetpack Compose resulting from our experiments in [TurnLab](https://github.com/fpqc/doxa/blob/Doxa/turnlab/README.md). 

Write each page as a regular composable and let **RetainedPager** handle movement.

**Android 15+ · Kotlin · [Apache 2.0](LICENSE)**

## Where page motion happens

![Stock Pager moves a lazy layout, RetainedPager moves graphics layers, a View redraws in the app window, and the experimental strip moves surfaces through SurfaceControl.](docs/motion.svg)

**Why the graphics layer matters.** Compose still owns everything above it, including text layout, selection, and annotations. RetainedPager moves the page at draw time, so a slide can skip repeated measurement and placement. A curl effect on the same layer bends the text and its saved highlights together.

The [experimental SurfaceControl strip](docs/compositor.md#turnlab-measurements) can move prepared pages without redrawing the app window. In [TurnLab](https://github.com/fpqc/doxa/blob/Doxa/turnlab/README.md), Doxa’s Android page-turn benchmark, the strip started moving frozen pages sooner than a standard Android View.

## Run the sample

Build with Android SDK 37 and JDK 21 or 24. Use `gradlew.bat` on Windows.

```sh
./gradlew :sample:assembleDebug
```

Run the [sample reader](sample/src/main/kotlin/io/github/fpqc/composecontent/sample/ReaderActivity.kt) on a hardware-accelerated device. Turn a page, switch to **Night**, then go back. The previous page should already use the new theme.

## Choose a viewport

| For | Use | Pages kept in composition |
| --- | --- | --- |
| Books and long documents | `ResidentViewport` | Current page and its immediate neighbors |
| Short documents | `ContentViewport` | Every page |

Both accept ordinary page composables. The library is available as a local Gradle module, with no published artifact yet.

[Integration and transitions](docs/guide.md) · [Experimental compositor](docs/compositor.md) · [Testing](docs/testing.md) · [Backlog](BACKLOG.md)
