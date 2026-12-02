# Bounded Y4M to HEVC experiment

Accept a canonical progressive square-pixel Y4M header with C420jpeg 8-bit YUV420p and untagged FRAME markers. Even width and height must each be 64–320, with at most 76,800 pixels, 12 frames, 2 seconds, 256 KiB input and 384 KiB output. Frame rate is a rational between 1 and 60 fps with numerator and denominator at most 99,999. Validation occurs before writing private temporary files and JNI rechecks numeric limits. libx265 uses fixed lossless options, two frame threads and a two-thread pool. The route uses no shell, free-form options, user-supplied paths, or network access. Other formats keep their existing path. The bounded bridge transfers small buffers and is not benchmarked for general media.

| Source | SHA-256 of archive | Included license files |
|---|---|---|
| [FFmpeg n9.0.2](https://github.com/FFmpeg/FFmpeg/releases/tag/n9.0.2) | `6e374ed621e48faa40639307dff48ba6fe574a509977956d2cce9669b7cc27e9` | `LICENSE.md`, `COPYING.GPLv2`, `COPYING.GPLv3`, `COPYING.LGPLv2.1`, `COPYING.LGPLv3` in the source archive |
| [x265 4.2](https://bitbucket.org/multicoreware/x265_git/downloads/) | `40b1ea0453e0309f0eba934e0ddf533f8f6295966679e8894e8f1c1c8d5e1210` | `COPYING` in the source archive |

NDK 28.2.13676358 targets Android API 28. The same `build.sh` recipe uses static C++ runtime, FFmpeg GPL/version3 and pthreads, a static x265 build, and the configured HEVC/rawvideo/PCM subset. CI writes source-license hashes and checks the AArch64 and x86-64 APK native libraries.
