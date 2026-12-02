"""Apply the bounded JNI prototype only to an isolated copy of the Android wrapper."""
import sys
from pathlib import Path

work = Path(sys.argv[1])
def replace(path, before, after):
    source = (work / path).read_text()
    assert source.count(before) == 1, path
    (work / path).write_text(source.replace(before, after))

replace("android/java/Main.java", 'case "refs":', '''case "native-pcm-aiff":
                            try {
                                reply(source,id,"ok",NativePcm.convert(this,a.getString(2)));
                            } catch (LinkageError unavailable) {
                                reply(source,id,"error","");
                            }
                            break;
                        case "refs":''')
replace("android/source/ui/mobile.js", "    const result=await engine(files,from,to,options);", '''    let result;
    const source = files.length === 1 ? files[0] : null;
    if (source?.bytes?.length <= 65536 && from.format.format === "wav" &&
        to.format.format === "aiff" && !Object.keys(options.settings || {}).length) {
      // Limited fixture prototype. Native code validates the entire bounded input again.
      const encoded = btoa(Array.from(source.bytes, byte=>String.fromCharCode(byte)).join(""));
      const native = await rpc("native-pcm-aiff", encoded);
      if (native.state === "ok") {
        const bytes = Uint8Array.from(atob(native.value), byte=>byte.charCodeAt(0));
        const name = source.name.replace(/\\.wav$/i,"") + ".aif";
        result = {files:[{bytes,name}], path:[from,to]};
      }
    }
    if (ticket!==stamp||options.abort?.aborted) return null;
    result ??= await engine(files,from,to,options);''')
replace("android/package.py", "    apk.write(build/'dex/classes.dex','classes.dex')",
        "    apk.write(build/'dex/classes.dex','classes.dex')\n"
        "    apk.write(wrapper.parent/'libconvert_pcm.so','lib/x86_64/libconvert_pcm.so',"
        "compress_type=zipfile.ZIP_STORED)")
replace("android/build.sh", '"$BT/zipalign" -f 4', '"$BT/zipalign" -P 16 -f 4')
