import createModule from "./pcm-core.js";
export async function convert(files, from, to, ctx) {
  if (!(self instanceof WorkerGlobalScope) || files.length !== 1 ||
      !["wav:aiff","aiff:wav"].includes(from.format + ":" + to.format)) {
    throw new Error("Single-thread prototype supports PCM WAV ↔ AIFF in the conversion worker");
  }
  if (Object.values(ctx?.options || {}).some(v => v !== undefined && v !== null && v !== "" && v !== "auto")) {
    throw new Error("Custom output settings require the full FFmpeg path");
  }
  const start = performance.now();
  const core = await createModule();
  core.FS.writeFile("input", new Uint8Array(files[0].bytes));
  const status = core._convert_pcm(to.format === "aiff" ? 1 : 0);
  if (status !== 0) throw new Error("FFmpeg PCM conversion failed: " + status);
  const bytes = core.FS.readFile("output");
  const name = files[0].name.replace(/\.[^./]+$/, "") + "." + to.extension;
  ctx.log("FFmpeg single-thread WASM in worker: " + (performance.now()-start).toFixed(1) + " ms");
  ctx.log("Successfully converted to " + name + " (" + bytes.length + " bytes)");
  return [{bytes,name}];
}
