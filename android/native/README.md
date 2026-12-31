# Convert Offline Native

[Türkçe](README.tr.md) · [Installation and basic use](../../README.md)

The native application ID is `org.offlineconvert.android.nativeapp`. The APK contains ARMv7, ARM64 and x86_64 executables. Android selects the matching ABI during installation. On Android 13 and later the English/Turkish selection also appears in Android's per-app language settings. Earlier versions store the choice inside the app.

## Converting files

Use the menu on a selected file to change its input reader, conversion steps or output settings. Use **Batch and archive options** to convert selected files together or archive the originals. You can save multiple outputs to a directory or ZIP file, then open or share them.

## Engines and compatibility

The pinned [Convert to it! snapshot](engine.lock.json) and [catalog parity check](../../tests/site_parity.py) define current coverage. Independent site handlers are compiled to machine code with Static Hermes and the Android NDK. Native tools cover documents and slides (Pandoc, Typst and MuPDF), images (ImageMagick), sound and video (FFmpeg and sound synthesis), archives, fonts, 3D models, data and code. Fonts and compiler resources ship with the app. For a recorded SDP or SAP session, select the associated RTP capture as well.

ZIP conversion and extraction preserve zero-byte files. ZIP extraction rejects duplicate paths and caps the total output at 512 MiB and 10,000 entries. BRUH and JPEG XR decoding produce 8-bit RGB output. BRUH stores no alpha, and the JPEG XR path uses the decoder’s 24-bit BMP output before encoding PNG.

Catalog coverage does not establish fidelity for every conversion. Basic nested CSS Grid and Flex layouts and native ECharts slide charts are supported. Typography, some PowerPoint effects and 3D shading can differ from browser output. ARMv7 uses Debian's ARM hard-float Pandoc 3.11 with its packaged runtime and reference data. The 64-bit builds use the pinned Termux version.

## Build

Use Linux, JDK 17 or 21, Android SDK Platform 35, Build Tools 35, NDK r28c, CMake, Ninja, Make, pkg-config, curl, dpkg-deb, patchelf, Node.js/npm, Python 3.10+ with fontTools and Brotli, Go 1.20.14 and Rust with the three Android targets installed. Set `KEYSTORE` and `STOREPASS_FILE` to private signing files.

```bash
export BT="$ANDROID_HOME/build-tools/35.0.0"
export ANDROID_JAR="$ANDROID_HOME/platforms/android-35/android.jar"
export GO120=/opt/go1.20.14/bin/go
rustup target add armv7-linux-androideabi aarch64-linux-android x86_64-linux-android
bash android/native/build-engine.sh "$ANDROID_HOME/ndk/28.2.13676358" build/native/engine armeabi-v7a arm64-v8a x86_64
INCLUDE_ENGINE_SOURCES=0 bash android/native/build-apk.sh build/native/apk build/native/Convert-Offline-Native.apk build/native/engine
```

The build scripts and lock files pin the native dependencies. App sources and third-party notices are included in the release. Set `INCLUDE_ENGINE_SOURCES=1` to include the additional engine source archives.

## Test

```bash
python3 tests/site_parity.py build/inputs/convert/cache.json
python3 tests/native_catalog.py --lib build/native/engine/lib/x86_64 --runtime build/native/runtime
python3 tests/site_native.py --lib build/native/engine/lib/x86_64 --runtime build/native/runtime --assets build/native/engine/site-assets
bash tests/native-probe/build.sh build/native/probe
adb install -r build/native/probe/probe.apk
adb shell am instrument -w -r org.offlineconvert.android.nativeprobe/org.offlineconvert.android.ParityProbe
```

Install the app and sign the instrumentation probe with the same key. On an x86_64 Linux host, use the matching Android linker, runtime libraries and `--qemu` to exercise ARM binaries.

## Release verification

The automated release checks every signed APK's package, certificate, version code and ABI. An Android 15 x86_64 emulator upgrades the previous signed release in place, preserves settings, and saves offline results through Android's file picker. The release uses those same tested bytes. See the [workflow](../../.github/workflows/native-release.yml) and [UI checks](../../scripts/release/verify-signed-upgrade.py).

The arm64-v8a and armeabi-v7a builds and package metadata are checked in CI. For physical coverage, use an ARM64 phone, a device with a 32-bit ARM Android runtime, and the appropriate signed APK on each. Install the previous signed APK, change an app setting, then run `adb install -r next.apk`. Enable airplane mode, verify the setting, and convert and save a synthetic WAV or PPTX using the file picker. Compare the result with the input and record the device, Android version and APK SHA-256. The x86_64 emulator results do not establish physical-device coverage.
