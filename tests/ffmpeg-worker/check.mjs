import fs from "node:fs";
import {pathToFileURL} from "node:url";
const create = (await import(pathToFileURL(process.argv[2]))).default;
let data = fs.readFileSync(process.argv[3]);
for (const mode of [1, 0]) {
  const core = await create();
  if (!(core.HEAPU8.buffer instanceof ArrayBuffer)) throw Error("Expected unshared WASM memory");
  core.FS.writeFile("input", data);
  const start = performance.now();
  if (core._convert_pcm(mode) !== 0) throw Error("FFmpeg smoke test failed");
  data = core.FS.readFile("output");
  console.log("PCM round trip", mode ? "AIFF" : "WAV", data.length, (performance.now()-start).toFixed(2), "ms");
}
fs.writeFileSync(process.argv[4], data);
