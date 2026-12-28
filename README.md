# Everpal Test

One APK that checks a Xiaomi everpal phone (evergo, evergreen, opal; MT6833, Mali-G57) on custom ROMs, Android 12 to 17.
37 tests: CPU, RAM, storage, sensors, GPU, Vulkan, video, display, touch, audio, call echo, cameras, network, GPS, DRM,
heavy web pages and background RAM. Each one gives PASS, WARN or FAIL. At the end you send one zip.

![Screenshots](preview.png)

The zip holds device info, results, a few seconds of test audio from the microphone, and logs. No photos.

## Build

`./build.sh` needs a JDK, Android platform 36, build-tools 36.0.0 and NDK 28.2.13676358. No Gradle, no libraries.
The APK goes to `../builds/app/`, signed with your debug key.

## Tools

- `bgmi-log.sh`: records CPU, GPU, RAM and temperatures while a game runs (needs root).
- `tools/build-watch.py`: live web page for a ROM build on a server. Its log file names match my own build scripts.
  Run `BUILD_HOST=user@server python3 tools/build-watch.py`, then open http://localhost:8790.

Icons are Material Symbols by Google (Apache 2.0).
