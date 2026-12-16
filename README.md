# Stillcut

Turn a video into full-resolution photos on Android 10 or later. Stillcut runs entirely on your device, including the small AI model that flags sharp, well-exposed frames and skips similar shots.

<p align="center">
  <img src="docs/screenshots/home.png" width="23%" alt="Choose a video in Stillcut">
  <img src="docs/screenshots/range.png" width="23%" alt="Choose start and end times with scroll wheels">
  <img src="docs/screenshots/frames.png" width="23%" alt="Browse extracted frames and AI picks">
  <img src="docs/screenshots/viewer.png" width="23%" alt="Inspect a frame and save it to the gallery">
</p>

## Extract a photo

1. Choose a clip, preview it, and swipe up to set the time range. Start with **00:00–00:01** or scroll the looping minute and second wheels.
2. Choose **All frames** to keep every frame at its original resolution, or **Every second** to keep one candidate per second.
3. Tap **Extract frames**. Look for the sparkle on AI picks, tap either edge to browse, and save your favorites to **Pictures/Stillcut** by default.

Open **Settings** to change the theme, time range, extraction interval, AI picks and gallery output. **About Stillcut** includes the version, GitHub links, privacy information and offline license notices.

A second of 4K footage at 60 fps produces 60 full-size JPEGs in **All frames** mode. Shorter ranges use less temporary storage.

## Build

Open the project in Android Studio with JDK 17 and run `./gradlew assembleLocal`. See the [development guide](docs/DEVELOPMENT.md) for SDK requirements, tests, model training, and credits.
