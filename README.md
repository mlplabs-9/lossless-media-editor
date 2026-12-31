# Lossless Media Editor

Lossless Media Editor (LLME) lets you keep the audio track you want, add subtitles, or join matching clips on your Android device. It works offline and saves your edits to a new file.

**In development** · [v0.7.0-alpha.1](https://github.com/mlplabs-9/lossless-media-editor/tree/v0.7.0-alpha.1) · Android API 26+ · ARM64 (`arm64-v8a`) · English and Hindi

## Try it with a dual-audio video

1. Open an MKV file with two audio tracks.
2. Open **Track Manager** (called **Tracks** in compact layouts). Keep the video selected and deselect the audio track you want to leave out.
3. Keep MKV as the output container. In the same tab, choose **Save New File**, select a destination, and tap **Save**.
4. Tap **Inspect New File**. The new file should contain the video and just the audio track you kept.

## What you can edit

| Task | What LLME does |
| --- | --- |
| Tracks | Inspect streams, keep or remove tracks, or extract a single audio or subtitle track. |
| Containers | Copy selected tracks into a compatible container (remux). Add external audio or subtitles and adjust their timing. |
| Metadata | Change track titles, language codes, and the **Default** and **Forced** flags. |
| Trim | Choose a range using timestamps, nearby video keyframes, or existing chapters. |
| Merge | Join compatible clips in order and optionally create chapters at clip boundaries. |

## What “lossless” means

LLME copies the selected audio and video streams without re-encoding them. Changing the container, timing, or metadata can change the file size and checksum.

- **Extract** saves one original track. It skips pending metadata edits, trim settings, and added tracks.
- Video cuts can shift to a nearby keyframe. Check **Effective cut** before saving.
- Trim and external tracks cannot be exported together. Save the trimmed file first, then open it to add external audio or subtitles.
- The output container must support the selected tracks. If LLME flags a track as incompatible, choose another container or leave that track out.

## Build and test

The [Android app](https://github.com/mlplabs-9/lossless-media-editor/tree/main/android) uses Kotlin and Jetpack Compose. UniFFI connects it to the [Rust core](https://github.com/mlplabs-9/lossless-media-editor/tree/main/core), which uses FFmpeg for media processing.

- [Android Debug APK](https://github.com/mlplabs-9/lossless-media-editor/blob/main/.github/workflows/android-debug.yml) builds the ARM64 libraries and generates Kotlin bindings. Each build uploads two artifacts. The `ci` APK checks the original app (`com.llme.app`). The unsigned `input` APK is for **LLME Test** (`com.llme.app.testing`) and requires separate verification and signing before installation.
  - APK names follow `LLME-<versionName>-c<versionCode>-<role>-<mode>-arm64-r<runId>-a<attempt>.apk`. The mode is `normal` or `cold`. Each archive contains one APK, its SHA-256 checksum and `build-info.json` with the source and tested commit IDs.
  - Artifacts are kept for 7 days by default. Pushes to `main` and manual Android builds with the extended retention option use up to 30 days, subject to repository limits.
- [Rust Core CI](https://github.com/mlplabs-9/lossless-media-editor/blob/main/.github/workflows/rust-core-ci.yml) lists the host dependencies and runs unit and integration tests, Clippy, and Cargo Audit.

To run the core tests on Linux, install Rust and Cargo, a C compiler, pkg-config, the FFmpeg command-line tools, and the development libraries for libavformat, libavcodec, and libavutil. Run this command from the repository root.

```sh
cargo test --manifest-path core/Cargo.toml
```
