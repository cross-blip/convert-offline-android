#!/usr/bin/env bash
set -euo pipefail
work=${1:?build directory required}
adb shell getprop ro.product.cpu.abi
adb shell dumpsys connectivity | grep -m 1 'Active default network: none'
adb shell 'mkdir -p /data/local/tmp/native-hevc'
adb push "$work/ffmpeg/ffmpeg" /data/local/tmp/native-hevc/ffmpeg
adb shell chmod 700 /data/local/tmp/native-hevc/ffmpeg
cd "$work"
python3 - <<'PY'
from pathlib import Path
w, h = 192, 128
Path("input.yuv").write_bytes(b"".join(
    bytes((x*3 + y*5 + i*19) % 220 + 16 for y in range(h) for x in range(w)) +
    bytes([100+i, 157-i]) * (w*h//4)
    for i in range(3)
))
PY
adb push input.yuv /data/local/tmp/native-hevc/input.yuv
timeout 60 adb shell 'cd /data/local/tmp/native-hevc &&
  ./ffmpeg -hide_banner -version &&
  time ./ffmpeg -hide_banner -nostdin -y -f rawvideo -pixel_format yuv420p -video_size 192x128 -framerate 25 -i input.yuv -frames:v 3 -c:v libx265 -preset ultrafast -x265-params lossless=1:pools=2:frame-threads=2:wpp=1 -f hevc video.hevc &&
  time ./ffmpeg -hide_banner -nostdin -y -threads 2 -i video.hevc -c:v rawvideo -pix_fmt yuv420p -f rawvideo decoded.yuv'
adb pull /data/local/tmp/native-hevc/video.hevc .
adb pull /data/local/tmp/native-hevc/decoded.yuv .
cmp input.yuv decoded.yuv
sha256sum input.yuv decoded.yuv video.hevc
stat -c '%n: %s bytes' input.yuv decoded.yuv video.hevc
echo 'Android native HEVC: three lossless frames bit-exact'
