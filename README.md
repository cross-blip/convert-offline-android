# Convert Offline for Android

[Türkçe](README.tr.md) · [Download the latest Native release](https://github.com/cross-blip/convert-offline-android/releases/latest) · [Add the F-Droid repository](https://fdroid.link/#https://github.com/cross-blip/convert-offline-fdroid/releases/download/repo?fingerprint=48FF9F1CEBD7A0351572448B18EE59967B3ED9F37E3783BAB593A29289A137FD)

Convert files on Android 9 or later. The native app ships its converters in the APK, runs without a browser or WebView, and needs no Internet permission. The Universal APK supports ARMv7, ARM64 and x86_64. Smaller APKs are available for each architecture. Native is currently in preview.

GitHub offers **ARM64** (`arm64-v8a`), **ARMv7** (`armeabi-v7a`), **x86_64**, and **Universal** (the APK without an architecture suffix). All have the same offline features. The developer F-Droid repository offers the same four signed APKs. The F-Droid client can select the APK for your device.

Choose one or more files, pick the output format, then tap **Convert** and choose where to save the result. You can also share files into the app from your file manager. For English or Turkish, open **More options → App language**. **System default** follows Android.

| Edition | Installation and updates |
| --- | --- |
| **Convert Offline Native** | Main development version. On F-Droid, search for **Convert Offline Native**. Native 0.12 and newer can update in place. |
| **Convert Offline 1.2.3** | The earlier WebView edition uses a separate package ID and can coexist with Native. [Classic download and documentation](https://github.com/cross-blip/convert-offline-android/tree/v1.2.3) |

The native app adapts the format handlers from **Convert to it!**, developed by **p2r3 (PortalRunner)** and contributors. Some visual details in HTML, slides and 3D scenes differ from the website. [Native engines, build and tests](android/native/README.md) · [Upstream project](https://github.com/p2r3/convert) · [License](LICENSE) · [Notices](NOTICE.md)

Native changes on `main` and new deployed upstream engines trigger a tested, developer-signed release. The engine is checked daily at 01:23 UTC. The developer F-Droid repository checks GitHub every two hours and imports the same APK. [Release workflow](.github/workflows/native-release.yml)

Native 0.12 and later use a new signing certificate. If you have Native 0.11 or earlier, remove it before installing the current release. Android removes app settings when the old app is uninstalled.
