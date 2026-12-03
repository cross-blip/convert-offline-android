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

replace("android/java/Main.java", 'case "refs":', '''case "native-hevc-status":
                            try {
                                if (NativeHevc.hasEncoder()) reply(source,id,"ok","FFmpeg/x265 JNI");
                                else reply(source,id,"native-error","x265 encoder missing");
                            } catch (LinkageError unavailable) {
                                reply(source,id,"jni-link-error",unavailable.getClass().getSimpleName());
                            }
                            break;
                        case "native-pcm-aiff":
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
                                reply(source,id,"jni-link-error",unavailable.getClass().getSimpleName());
                            } catch (java.io.IOException nativeError) {
                                android.util.Log.e("NativeFFmpeg","Native conversion failed", nativeError);
                                String message = nativeError.getMessage();
                                reply(source,id,"native-error",message != null && message.startsWith("Native HEVC returned ")
                                        ? message : "I/O or output validation failed");
                            }
                            break;
                        case "refs":''')
replace("android/source/ui/mobile.js", "    const result=await engine(files,from,to,options);", r'''    let result;
    const source = files.length === 1 ? files[0] : null;
    const fromFormat = from.format.format, toFormat = to.format.format;
    const pcm = fromFormat === "wav" && toFormat === "aiff" && source?.bytes?.length <= 65536;
    const hevc = fromFormat === "yuv4mpegpipe" && toFormat === "hevc";
    const custom = Object.values(options.settings || {}).some(
      value => value !== undefined && value !== null && value !== "" && value !== "auto"
    );
    if (hevc || (pcm && !custom)) {
      if (hevc && (!source || custom || source.bytes.length > 262144)) {
        throw new Error(!source ? "Native HEVC accepts exactly one Y4M file"
          : custom ? "Native HEVC requires default conversion settings. Reset custom settings and try again."
          : "Native HEVC input exceeds 256 KiB");
      }
      const encoded = btoa(Array.from(source.bytes, byte=>String.fromCharCode(byte)).join(""));
      let native, deadline;
      try {
        const request = rpc(hevc ? "native-hevc" : "native-pcm-aiff", encoded);
        const timeout = new Promise((_, reject) => {
          deadline = setTimeout(() => reject(new Error("No JNI response within 20 seconds")), 20000);
        });
        native = await Promise.race([request, timeout]);
      } catch (error) {
        if (hevc) throw new Error("Native HEVC bridge: " + error.message);
      } finally {
        clearTimeout(deadline);
      }
      if (hevc && native.state !== "ok" && native.state !== "invalid-input")
        throw new Error("Native HEVC (" + native.state + "): " + (native.value || "No native result"));
      if (hevc && native?.state === "ok") setNativeStatus("FFmpeg/x265 JNI · conversion complete");
      if (native?.state === "invalid-input") throw new Error("Native HEVC input rejected: " + native.value);
      if (native?.state === "ok") {
        const bytes = Uint8Array.from(atob(native.value), byte=>byte.charCodeAt(0));
        const name = source.name.replace(/\.[^.]+$/,"") + (hevc ? ".hevc" : ".aif");
        result = {files:[{bytes,name}], path:[from,to]};
      }
    }
    if (ticket!==stamp||options.abort?.aborted) return null;
    if (hevc && !result) throw new Error("Native HEVC produced no result");
    result ??= await engine(files,from,to,options);''')
replace("android/package.py", "    apk.write(build/'dex/classes.dex','classes.dex')",
        "    apk.write(build/'dex/classes.dex','classes.dex')\n"
        f"    apk.write(wrapper.parent/'libconvert_pcm.so','lib/{abi}/libconvert_pcm.so',"
        "compress_type=zipfile.ZIP_STORED)")
replace("android/build.sh", '"$BT/zipalign" -f 4', '"$BT/zipalign" -P 16 -f 4')

replace("android/source/ui/mobile.js", "async function init(){", r'''function setNativeStatus(message) {
  const marker = document.getElementById("hevc-test-marker");
  if (marker) marker.textContent = "HEVC Test R2 · @BUILD_ABI@ · " + message;
}

async function init(){'''.replace("@BUILD_ABI@", abi))
replace("android/source/ui/mobile.js", '    const hello=await rpc("hello");',
        '''    const status = await rpc("native-hevc-status");
    setNativeStatus(status.state === "ok" ? "FFmpeg/x265 JNI · ready" : status.state + " · " + status.value);
    const hello=await rpc("hello");''')
replace("android/source/ui/mobile.js", "  clearInterval(wait);engine=window.tryConvertByTraversing;",
        "  clearInterval(wait);engine=window.tryConvertByTraversing;\n  window.tryConvertByTraversing=runConversion;")
replace("android/source/ui/mobile.js", "    window.tryConvertByTraversing=runConversion;\n", "")
replace("android/source/ui/mobile.js", "  ensureViewport();mount();localize(document.body);",
        '''  const marker = document.createElement("div");
  marker.id = "hevc-test-marker";
  marker.style.cssText = "position:fixed;top:0;left:0;right:0;z-index:9999;background:#142847;color:#fff;padding:3px;text-align:center;font:12px sans-serif;pointer-events:none";
  document.body.append(marker);
  setNativeStatus("checking JNI bridge");
  ensureViewport();mount();localize(document.body);''')
replace("android/source/ui/mobile.js", '  }catch(e){tell(e.message);rpc("incompatible").catch(()=>{});}',
        '  }catch(e){setNativeStatus("Bridge error: " + e.message);tell(e.message);rpc("incompatible").catch(()=>{});}')
