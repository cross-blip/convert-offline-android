"""Apply typed JNI test routes only to an isolated copy of the Android wrapper."""
import sys
from pathlib import Path

work = Path(sys.argv[1])
abi = sys.argv[2]
assert abi in ("x86_64", "arm64-v8a")

def replace(path, before, after):
    source = (work / path).read_text()
    assert source.count(before) == 1, path
    (work / path).write_text(source.replace(before, after))

replace("android/java/Main.java", 'case "refs":', '''case "native-pcm-aiff":
                        case "native-hevc":
                            if (!alive(source)) return;
                            try {
                                String value = op.equals("native-hevc")
                                        ? NativeHevc.convert(this,a.getString(2))
                                        : NativePcm.convert(this,a.getString(2));
                                reply(source,id,"ok",value);
                            } catch (NativeHevc.InvalidInput invalid) {
                                android.util.Log.i("NativeFFmpeg","HEVC input rejected: " + invalid.getMessage());
                                reply(source,id,"invalid-input",invalid.getMessage());
                            } catch (LinkageError unavailable) {
                                reply(source,id,"error","");
                            }
                            break;
                        case "refs":''')
replace("android/source/ui/mobile.js", "    const result=await engine(files,from,to,options);", r'''    let result;
    const source = files.length === 1 ? files[0] : null;
    const fromFormat = from.format.format, toFormat = to.format.format;
    const pcm = fromFormat === "wav" && toFormat === "aiff" && source?.bytes?.length <= 65536;
    const hevc = fromFormat === "yuv4mpegpipe" && toFormat === "hevc" && source !== null;
    if ((pcm || hevc) && !Object.keys(options.settings || {}).length) {
      if (hevc && source.bytes.length > 262144) throw new Error("Native HEVC input exceeds 256 KiB");
      const encoded = btoa(Array.from(source.bytes, byte=>String.fromCharCode(byte)).join(""));
      const native = await rpc(hevc ? "native-hevc" : "native-pcm-aiff", encoded);
      if (native.state === "invalid-input") throw new Error("Native HEVC input rejected: " + native.value);
      if (native.state === "ok") {
        const bytes = Uint8Array.from(atob(native.value), byte=>byte.charCodeAt(0));
        const name = source.name.replace(/\.[^.]+$/,"") + (hevc ? ".hevc" : ".aif");
        result = {files:[{bytes,name}], path:[from,to]};
      }
    }
    if (ticket!==stamp||options.abort?.aborted) return null;
    result ??= await engine(files,from,to,options);''')
replace("android/package.py", "    apk.write(build/'dex/classes.dex','classes.dex')",
        "    apk.write(build/'dex/classes.dex','classes.dex')\n"
        f"    apk.write(wrapper.parent/'libconvert_pcm.so','lib/{abi}/libconvert_pcm.so',"
        "compress_type=zipfile.ZIP_STORED)")
replace("android/build.sh", '"$BT/zipalign" -f 4', '"$BT/zipalign" -P 16 -f 4')
