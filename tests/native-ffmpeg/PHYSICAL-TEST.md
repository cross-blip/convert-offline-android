# Convert Offline HEVC Test R2

1. Verify `sha256sum -c SHA256SUMS`. Install `Convert-Offline-HEVC-Test-R2-arm64.apk` on an arm64 Android device. The launcher entry is **Convert Offline HEVC Test R2**, package `org.offlineconvert.android.hevctestdiag`. It installs alongside Convert Offline and the previous HEVC test. Launch R2 and confirm the in-app marker says `HEVC Test R2 · arm64-v8a · FFmpeg/x265 JNI · ready`.
2. Copy the three Y4M files to Downloads. Enable airplane mode and disable Wi-Fi. Open each of the two valid videos in the test app, keep default conversion settings, select `.hevc Raw HEVC video` and save through Android's file picker.
3. Decode the two HEVC files with `ffmpeg -v error -i FILE.hevc -f rawvideo -pix_fmt yuv420p - | sha256sum`. Open the third fixture and confirm the app rejects it before producing any HEVC output.

| Fixture | Expected result |
|---|---|
| `native-small.yuv4mpegpipe` | 128×96, 7 frames, 129024 decoded bytes, SHA-256 `bc9277da7c397de68d718239ebf9b518b39cb071085abb095e9562f2a1e0797f` |
| `native-wide.yuv4mpegpipe` | 256×144, 4 frames, 221184 decoded bytes, SHA-256 `332e62fc742a4494d980775a59cba20dabd42b04257662c28284e53c76162b97` |
| `native-too-many.yuv4mpegpipe` | 13 frames, rejected because the frame limit is 12 |

Temporary CI signing details are in SIGNATURE.txt. Runtime behavior on physical arm64 Android is the purpose of this test.
