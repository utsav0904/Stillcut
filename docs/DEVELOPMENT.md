# Stillcut development guide

Stillcut extracts photos from video on Android 10 or newer. It uses Kotlin, Jetpack Compose, Material 3, Media3 for playback, and the Android media decoder for frame analysis. The APK includes the trained model. It has no internet permission.

## Use the app

1. Tap **Select video** and pick one clip in Android’s video picker.
2. Play or scrub the clip. Tap **Choose time range** or swipe up on the bottom panel.
3. By default, new clips and **Reset** start at **00:00–00:01**. The minute and second wheels loop between 00 and 59 independently. Clips of an hour or longer also show hours. Drag the filmstrip handles for fine adjustment. Tap either time heading to enter seconds with millisecond precision or use the paused playhead. A warning appears if the times match, are reversed or fall outside the clip.
4. **All frames** is the default. It keeps every decoded frame at the source resolution. One full second of constant-rate 3840 × 2160 footage produces 30 UHD images at 30 fps or 60 at 60 fps. Counts for variable-rate clips follow actual timestamps. **Every second** keeps one candidate per second. Both modes include the start and exclude the effective end.
5. Tap **Extract frames**. Browse the grid or select **AI picks**. A green sparkle marks a recommendation. **Best** identifies the highest-scoring recommendation. The viewer also labels other clear frames. If nothing meets both focus and exposure thresholds, the grid has no recommendations.
6. Open a frame. Tap its left or right edge, swipe, or tap a thumbnail to navigate. Slide the filmstrip to preview the frame nearest the center. The centered thumbnail appears slightly larger. With haptics enabled, the strip ticks as the center moves to another frame and snaps into place when scrolling stops. **Save to gallery** defaults to a full-resolution JPEG in Pictures/Stillcut. The **Saved** filter covers the current clip and session.

When the end is set to the last whole second, Stillcut includes any remaining fraction. For a 5.5-second clip, **00:04–00:05** covers the last 1.5 seconds. **Every second** chooses one frame from that entire final interval. For clips shorter than a second, the default range covers the whole clip.

## Settings

The gear on the home screen opens Settings. Preferences are local and survive restarts. **Reset settings** restores the defaults without touching media.

- **Appearance** follows the system or uses light, dark or AMOLED black. Android 12 and newer can use device colors. Turn them off to choose a custom accent. **Enable zoom** is on by default. Pinch between 1× and 8× or double-tap to zoom to 2× around a detail. Drag to pan. Double-tap again to fit the frame and resume edge taps and swipes. The filmstrip switches frames at any zoom and resets magnification. Turn off zoom to restore immediate edge taps. Zoom only affects the viewer. Haptics respect the device setting. Reduced and Off adjust Stillcut’s transitions. Android and Material components keep their own feedback.
- **Extraction** sets the initial mode and range for new clips and Reset. The sampling interval can be 1–60 seconds. The last partial second is merged into the last selected interval. You can also control screen wake and large extraction warnings.
- **Save photos** offers JPEG quality 80–100, PNG or WebP. Optional size limits fit the frame inside a 4K, 1080p or 720p box while preserving orientation and aspect ratio. Small frames are never enlarged. Folder names refer to a single subfolder of Pictures. A filename prefix is followed by the save time and video timestamp.
- **AI picks** controls sensitivity, exposure weighting, similar-frame suppression, the Best badge and optional viewer details. With AI off, no model is loaded and interval mode keeps the first decoded frame per interval.
- **Storage** shows available space and preview cache usage. Manual cleanup only targets the app’s previews directory. Startup cleanup always removes leftover files from older versions. Leaving results prompts before discarding unsaved frames.
- **About Stillcut** shows the developer, version and build number. Tap the version to copy the app and Android versions. GitHub links open externally. Help, privacy and license notices are available offline. The Gradle task `syncNotices` copies the repository license, Manrope license and Material Symbols license into generated assets.

## Build and verify

Open the project root in Android Studio, or set ANDROID_HOME to an SDK with platform 36, NDK 28.2.13676358 and CMake 3.22.1 installed. Use JDK 17. The project includes the Gradle wrapper.

```sh
./gradlew assembleLocal
./gradlew testDebugUnitTest lintDebug
# With an emulator or test device connected
./gradlew connectedDebugAndroidTest
```

The installable APK is at `app/build/outputs/apk/local/app-local.apk`. This variant has code and resource shrinking enabled and uses the local Android debug signing key. Configure a separate signing key for store distribution. The release build type is unsigned.

For a separate **Debug Stillcut** installation (`dev.stillcut.debug`), run `./build_debug.sh`. Supply a device serial when multiple devices are connected.

For an interactive local release, run `./scripts/release.sh`. Each step accepts **Enter** to proceed or **n** to skip. The script reads the current version from Gradle, copies the APK to `~/Downloads/Stillcut` by default, and prints GitHub commands for manual use. Set `STILLCUT_RELEASE_DIR` to use a different output directory.

### Versioning

The current version is `0.0.8` with Android version code `10`. For the next improvement set `versionName` to `0.0.9` and `versionCode` to `11` in `app/build.gradle.kts`. Continue incrementing the patch number and the internal code for each subsequent update. Rebuilding the same version for testing does not change either number. Use the same signing key for compatible updates.

The decoder tests cover rotation, exact time ranges and all 90 source-sized JPEGs from two one-second 4K videos at 30 and 60 fps. The tests also check full-size opening without access to the source or a thumbnail. They use short generated test patterns in `app/src/androidTest/assets`. Recreate them with FFmpeg using `app/src/androidTest/make-fixtures.sh`. They never ship in the APK.

## How recommendations work

- The decoder seeks to the previous sync frame, then reads presentation timestamps in microseconds. It scores every frame in the interval, including non-keyframes.
- The local neural network examines 25 luminance patches, including nine near the center. It averages the four highest scores. For frames with a short edge of at least 480 pixels and a native score below 0.90, it also checks patches at half scale. The higher of the native score and 90% of the half-scale score determines focus. At the default settings, frames need at least 0.75 focus and 0.35 exposure to be labeled clear.
- Within each sampling interval, clear frames take priority. All frames mode ranks picks by second. The ranking combines model confidence with an exposure term. The best clear candidates are compared using a 64-bit visual difference hash. Similar shots less than five seconds apart receive at most one recommendation.
- Relevance here means a clear, reasonably exposed and visually distinct moment. Stillcut does not recognize people, infer story importance, or detect closed eyes. Fine textures, strong noise, subtitles and low-detail scenes can affect the ranking.

## Model

`app/src/main/assets/focus.bin` is a 1,944-byte multilayer perceptron. Its layers have 18, 16, 8 and 1 units. It uses standardized multiscale gradient and Laplacian features, two ReLU layers and a sigmoid output. `Focus.kt` implements inference directly in Kotlin. No model download or Python installation is required on Android.

`model/train.py` uses eleven sample images distributed with scikit-image to create 12,126 labeled patches with varying focus, motion blur, noise, exposure and compression. A separate group of four images supplies 2,704 evaluation patches. The training run produced an ROC AUC of 0.8998. At a patch threshold of 0.75 it measured 95.0% precision and 59.5% recall for the clear class. These measurements apply to these simulated patch examples only. They do not measure whole-video accuracy.

To retrain, run these commands from the project root with Python 3.12. Training replaces the bundled weights.

```sh
python3.12 -m venv .venv
.venv/bin/pip install -r model/requirements.txt
OPENBLAS_NUM_THREADS=1 .venv/bin/python model/train.py
```

## Storage and limitations

- Each extraction uses one temporary file in the private `cache/previews` directory. Stillcut opens it and removes its directory entry before writing any pixels. Full JPEGs and thumbnails are read by offset through its open handle. This still uses storage while the session is active.
- Leaving the grid, starting the next interval, canceling, failing or finishing the activity releases the interval. Process death also closes the handle. Switching apps or rotating the screen keeps the active session. Saved gallery photos are separate. Cleanup releases storage and bitmap references without guaranteeing physical overwriting of flash or RAM.
- A small native converter in `app/src/main/cpp/pixels.c` reads decoder planes, honors their crop, stride, orientation and SDR color metadata, and writes a reusable full-size bitmap. The app stores each result as a JPEG at quality 100. JPEG is lossy even at this setting.
- The initial frame is loaded at full resolution before the viewer opens. Adjacent frames are prefetched for taps and swipes. The viewer never inflates a low-resolution thumbnail. Default gallery saves copy that JPEG byte for byte. Custom exports decode the original frame again to avoid another lossy conversion. They require continued access to the source video.
- Preparing full-resolution files during extraction takes time. **All frames** can need substantial temporary storage, especially with 4K/60 clips. Use a shorter interval for large clips. The preflight estimate allows two thirds of a byte per source pixel plus 32 KiB per thumbnail. Actual sizes vary with content. The app still checks free space during extraction when warnings are disabled.
- Video support depends on the device decoder. The conversion targets 8-bit SDR. HDR tone mapping, protected media and unusual pixel formats are outside the tested scope.

## Credits

Manrope is distributed under the SIL Open Font License in `docs/Manrope-OFL.txt`. The rounded Material Symbols vector paths are from Google under the Apache 2.0 license in `docs/Material-Symbols-Apache.txt`. The original landing artwork and generation prompt are documented in `docs/artwork.txt`.

The README shows Stillcut running on Android 15. The demo clip uses sample images distributed with scikit-image (coffee, rocket, Chelsea, camera, astronaut and motorcycle). It is separate from the app and its synthetic decoder tests.
