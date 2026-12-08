# Ember Reader

A tiny, offline EPUB reader for Android with a Play Books–style interface, built around three things Play Books doesn't do:

- **Reads your EPUBs where they already are.** Point it at a folder on your phone once; every `.epub` inside shows up in the library. No uploading, no downloading, no copies. You can also "Open with → Ember Reader" from any file manager.
- **The whole book scrolls continuously.** No page turns: chapters flow into each other as you scroll up or down.
- **Picks up on the exact paragraph you left.** Your position is saved automatically as you read (by chapter + paragraph + offset, not by page), so it survives font, size and margin changes and app restarts.

## Features

- Library grid with covers, author and % read, sorted by last opened
- **Libraries**: make your own (e.g. Novels, Manga, Study) from the title menu. Each library can watch its own folders, and a book can be in several. "All books" always has everything, and the app reopens the library you were last in.
- Themes: Light, Sepia, Dark, Black
- **Night light**: on the Light and Sepia themes, a warm orange filter with adjustable *Warmth* (amber → deep orange) and *Intensity*. It works like a screen filter (multiply), so whites turn orange while blacks stay black. On the Dark and Black themes, it switches to a pure black page with amber text (`#EBA365`).
- Typeface: Original (publisher's), Literata (Play Books' default typeface, bundled), Serif, Sans, Mono
- **Pinch to zoom** the text: pinch in or out to change the text size; the page re-flows and your paragraph stays on screen
- Text size, line spacing, margins, alignment (left by default, for even word spacing; publisher or justify optional). Words are never split across lines, and centred titles and scene breaks keep the book's own alignment.
- Brightness override, keep screen on, volume keys scroll one screen
- Table of contents, manual bookmarks (tap the bookmark icon; long-press it to list them)
- Progress scrubber to jump anywhere in the book
- **Dictionary & translator**: select text, then choose **Copy**, **Dictionary** (Wiktionary definitions) or **Translate** (into 25 languages, via MyMemory, with a shortcut to the Google Translate app if installed). The source language is detected automatically (from the alphabet, or by the translation service), or you can fix it per book. The card shows which language was used.
- Swipes starting on the bottom edge (the system's home / show-navigation gesture) are ignored by the page, so leaving the app doesn't fling the book.
- Footnotes and internal links, with a "Back to where you were" button
- Optional publisher styles

## Lightweight by design

- ~0.5 MB APK. Plain Java + Android framework, **zero third-party libraries** (no AndroidX, no Compose).
- **Offline reading.** The network is used only when you look up a word. The reading page itself can't load anything from the internet: every request is answered locally, and anything else is refused.
- Books are opened straight from storage through the system file picker. Only a small cover thumbnail and the metadata are stored.
- Only the chapters near your position are kept in memory; the rest are loaded as you scroll and dropped once you're past them.

## Install

Download `app-release.apk` from [Releases](../../releases) and open it on your phone (allow "install unknown apps" for your browser/file manager). Requires Android 7.0+.

On first launch, tap **Choose folder** and pick the folder holding your EPUBs (e.g. `Download` or `Books`).

## Build

```sh
./gradlew assembleRelease   # or assembleDebug
```

Needs JDK 17+ and the Android SDK (compileSdk 36). `gradle.properties` caps Gradle at 1 GB of heap with a single worker, so it builds on small machines.

## How it works

- `Epub.java` parses `container.xml`, the OPF, and the NCX/nav table of contents with the platform XML pull parser, and reads entries straight from the zip through the file descriptor the system picker hands out.
- `ReaderActivity` hosts a WebView that loads `assets/reader/index.html`. Every request is answered locally (`shouldInterceptRequest`) from the app's assets or from the zip.
- `reader.js` fetches chapters on demand and inserts them into one long page, keeping your paragraph anchored while content is added above. It reports the position back to the app (debounced), and that saved position is your automatic bookmark.

## License

Code: MIT (see `LICENSE`). Literata font: SIL Open Font License (`app/src/main/assets/reader/fonts/OFL.txt`). Icons: Material Icons (Apache 2.0).

## Releasing

Releases are built and signed by GitHub Actions (`.github/workflows/release.yml`):

1. Bump `versionCode` / `versionName` in `app/build.gradle` and commit.
2. `git tag v1.0.2 && git push --tags`

The workflow restores the signing key from the encrypted repository secrets `EMBER_KEYSTORE_B64` and `EMBER_KEYSTORE_PASSWORD`. It refuses to publish an APK signed with any other key, then attaches the APK to the release.
