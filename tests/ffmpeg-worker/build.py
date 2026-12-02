"""Build the companion PCM worker; the application's full FFmpeg recipe stays intact."""
from pathlib import Path
import sys
recipe = Path(sys.argv[1])
recipe.with_name("requirements.config.ts").write_text("export default [];\n")
recipe.write_text("""
mkdir -p "$PREFIX/lib"
emconfigure ./configure --prefix="$PREFIX" --target-os=none --arch=x86_32 \\
  --enable-cross-compile --cc=emcc --cxx=em++ --ld=emcc --nm=emnm --ar=emar --ranlib=emranlib \\
  --disable-programs --disable-doc --disable-pthreads --disable-asm --disable-autodetect \\
  --disable-debug --disable-stripping --disable-runtime-cpudetect --enable-gpl --enable-version3 \\
  --disable-everything --enable-protocol=file --enable-demuxer=wav,aiff --enable-muxer=wav,aiff \\
  --enable-decoder=pcm_s16le,pcm_s16be --enable-encoder=pcm_s16le,pcm_s16be
emmake make $JOBS libavformat/libavformat.a libavcodec/libavcodec.a libavutil/libavutil.a
emcc -O3 --no-entry -sMODULARIZE -sEXPORT_ES6 -sENVIRONMENT=worker,node -sALLOW_MEMORY_GROWTH \\
  -sFORCE_FILESYSTEM -sEXPORTED_RUNTIME_METHODS=FS,HEAPU8 -sEXPORTED_FUNCTIONS=_convert_pcm \\
  -I. "$RECIPE_DIR/audio.c" libavformat/libavformat.a libavcodec/libavcodec.a libavutil/libavutil.a \\
  -o "$OUT_DIR/pcm-core.js"
""")
