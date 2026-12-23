# Compose Content

An experimental Android library for turning pages written in Jetpack Compose. The default **RetainedPager** slides pages by moving their graphics layers without repeating layout on every frame. Text, images, and annotations can still update through ordinary Compose state.

**Android 15+ · Kotlin · [Apache 2.0](LICENSE)**

## Where page motion happens

![Stock Pager moves a lazy layout, RetainedPager moves graphics layers, a View redraws in the app window, and the experimental strip moves surfaces through SurfaceControl.](docs/motion.svg)

The [experimental SurfaceControl strip](docs/compositor.md#turnlab-measurements) can move prepared pages without redrawing the app window. TurnLab measured earlier motion with frozen pages. RetainedPager keeps live content and interaction in the Compose tree.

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
