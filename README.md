# Compose Content

Compose Content is an experimental Android library that **separates content preparation from presentation**. Write each page as an ordinary Jetpack Compose function. The default **RetainedPager** keeps prepared pages in composition and moves their graphics layers without asking Compose to recompose or lay out the pages on every frame.

In an ebook reader, Compose can prepare the next page while you read the current one. If a read-aloud highlight moves onto that page before you turn to it, Compose can update the highlight offscreen. The page stays live while it waits.

The same approach fits slide decks, sheet music, comics, and document viewers. Choose a viewport that keeps either neighboring pages or the whole document ready. Compose Content grew out of [TurnLab](https://github.com/fpqc/doxa/blob/Doxa/turnlab/README.md), Doxa’s Android page-turn benchmark.

**Android 15+ · Kotlin · [Apache 2.0](LICENSE)**

## Where page motion happens

![Stock Pager moves a lazy layout, RetainedPager moves graphics layers, a View redraws in the app window, and the experimental strip moves surfaces through SurfaceControl.](docs/motion.svg)

Compose still handles text layout, selection, and annotations. Apply a curl effect to the page layer and the text and its saved highlights bend together.

The [experimental SurfaceControl strip](docs/compositor.md#turnlab-measurements) can move prepared pages without redrawing the app window. In TurnLab, the strip started moving frozen pages sooner than a standard Android View.

## Run the sample

Build with Android SDK 37 and JDK 21 or 24. Use `gradlew.bat` on Windows.

```sh
./gradlew :sample:assembleDebug
```

Run the [sample reader](sample/src/main/kotlin/io/github/fpqc/composecontent/sample/ReaderActivity.kt) on a hardware-accelerated device. Turn a page, switch to **Night**, then go back. The previous page should already use the new theme.

## Choose a viewport

| For | Use | Pages kept in composition |
| --- | --- | --- |
| Books and long documents | `ResidentViewport` | Current page and its immediate neighbors, plus at most one prepared page ahead in overview |
| Short documents | `ContentViewport` | Every page |

Both accept ordinary page composables. The library is available as a local Gradle module, with no published artifact yet.

[Integration and transitions](docs/guide.md) · [Experimental compositor](docs/compositor.md) · [Testing](docs/testing.md) · [Backlog](BACKLOG.md)
