from pathlib import Path
import sys
recipe=Path(sys.argv[1])
s=recipe.read_text().replace(" -pthread","").replace("--disable-autodetect", "--disable-programs --disable-pthreads --disable-autodetect").replace("--disable-install-bins","--disable-multithread --disable-install-bins").replace("-DAOM_TARGET_CPU", "-DCONFIG_MULTITHREAD=0 -DAOM_TARGET_CPU")
s=s[:s.index("emmake make $JOBS ffmpeg-core.js")]+'''
emmake make $JOBS install-libs install-headers
export PKG_CONFIG_PATH="$PREFIX/lib/pkgconfig:$PWD/ffbuild"
emcc -O3 --no-entry -sMODULARIZE -sEXPORT_ES6 -sENVIRONMENT=worker,node -sALLOW_MEMORY_GROWTH -sFORCE_FILESYSTEM -sEXPORTED_RUNTIME_METHODS=FS -sEXPORTED_FUNCTIONS=_convert_pcm -I. -I"$PREFIX/include" "$RECIPE_DIR/audio.c" -Llibavformat -Llibavcodec -Llibavutil -Llibswresample -L"$PREFIX/lib" $(pkg-config --static --libs libavformat libavcodec libavutil) -lstdc++ -o "$OUT_DIR/pcm-core.js"
'''
s=s.replace('--target-os=none','--prefix="$PREFIX" --target-os=none')
recipe.write_text(s)
