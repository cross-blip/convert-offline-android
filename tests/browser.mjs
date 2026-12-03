import assert from "node:assert/strict";
import {after, before, test} from "node:test";
import {createServer} from "node:http";
import {readFile} from "node:fs/promises";
import {resolve, extname, sep} from "node:path";
import {chromium} from "playwright-core";

const repo = new URL("../", import.meta.url).pathname;
const engine = resolve(process.env.ENGINE || repo + "build/inputs/convert");
const adapter = resolve(process.env.ADAPTER || repo + "android/web");
const png = Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAMAAAACCAIAAAASFvFNAAAAFUlEQVR4nGO0T7rEwMDAwMDAxAADABm/AXcQACcwAAAAAElFTkSuQmCC", "base64");
let server, browser, origin;

before(async () => {
  server = createServer(async (req, res) => {
    const path = new URL(req.url, "http://localhost").pathname;
    res.setHeader("Cross-Origin-Opener-Policy","same-origin");
    res.setHeader("Cross-Origin-Embedder-Policy","require-corp");
    if (path.startsWith("/input/")) return res.end(png);
    if (path === "/convert/mini-coi.js") return res.end();
    const [prefix, base] = Object.entries({"/convert/":engine,"/android/":adapter,"/ui/":repo+"android/source/ui"})
      .find(([p]) => path.startsWith(p)) || [];
    if (!base) {res.writeHead(404);return res.end();}
    const file = resolve(base,path.slice(prefix.length));
    if (!file.startsWith(resolve(base)+sep)) {res.writeHead(404);return res.end();}
    try {
      let data = await readFile(file);
      if (path === "/convert/index.html") data = data.toString().replace("<head>", "<head><script src='/android/bridge.js'></script><link rel='stylesheet' href='/android/mobile.css'>");
      const types = {".js":"application/javascript",".wasm":"application/wasm",".html":"text/html",".css":"text/css",".json":"application/json"};
      res.setHeader("Content-Type",types[extname(file)] || "application/octet-stream");
      res.end(data);
    } catch {res.writeHead(404);res.end();}
  });
  await new Promise(resolve => server.listen(0,"127.0.0.1",resolve));
  origin = "http://127.0.0.1:"+server.address().port;
  browser = await chromium.launch({executablePath:process.env.CHROME_BIN, args:["--no-sandbox","--disable-dev-shm-usage"]});
});
after(async () => {await browser?.close();server?.close();});

function share(id, names) {
  return {id, files:names.map(name => ({key:name, name:name+".png", type:"image/png"}))};
}
async function pageWithHost(t, host) {
  const context=await browser.newContext({locale:"en-US",viewport:{width:420,height:850}});
  t.after(()=>context.close());
  await context.route("**/*", route=>route.request().url().startsWith(origin+"/")?route.continue():route.abort());
  await context.exposeFunction("androidReply",host);
  await context.addInitScript(()=>document.addEventListener("DOMContentLoaded",()=>{
    const ports=new MessageChannel();
    ports.port1.onmessage=async({data})=>{
      const [id,op,...args]=JSON.parse(data);
      const [state,value]=await window.androidReply(op,...args);
      ports.port1.postMessage(JSON.stringify([id,state,value]));
    };
    window.postMessage("convert-offline",location.origin,[ports.port2]);
  }));
  const page=await context.newPage();
  page.setDefaultTimeout(20000);
  await page.goto(origin+"/convert/index.html");
  return page;
}
async function convertWebP(page) {
  await page.locator(".format-card").filter({hasText:/^\.WEBP/i}).first().click();
  await page.locator(".conversion-primary-action").click();
}
for (const sameFolder of [true,false]) {
  test("partial batch retry in "+(sameFolder?"the same folder":"a different folder"),async t=>{
    let inbox=share("photos",["first","second"]), attempt=0, folder, name, chunks;
    const saved=[];
    const page=await pageWithHost(t,async(op,...args)=>{
      if(op==="hello") return ["ok",true]; // also exercise both trial conversions
      if(op==="inbox") return ["ok",inbox];
      if(op==="accepted") inbox=null;
      if(op==="refs") return ["ok",args[0].map(()=>null)];
      if(op==="folder"){attempt++;folder=attempt===1||sameFolder?"A":"B";return ["ok",folder];}
      if(op==="open"){
        name=args[0];chunks=[];
        if(attempt===1&&name==="second.webp")return ["error",""];
      }
      if(op==="chunk")chunks.push(Buffer.from(args[0],"base64"));
      if(op==="finish"){
        assert.equal(Buffer.concat(chunks).subarray(8,12).toString(),"WEBP");
        saved.push(folder+"/"+name);return ["saved",[String(saved.length),name]];
      }
      return ["ok",""];
    });
    await convertWebP(page);
    const save=page.getByRole("button",{name:"Save to one folder"});
    await save.click();await page.getByText(/Could not write the file/).waitFor();
    await save.click();await page.getByText("Saved · 2",{exact:true}).waitFor();
    assert.deepEqual(saved,sameFolder?["A/first.webp","A/second.webp"]:["A/first.webp","B/first.webp","B/second.webp"]);
    assert.equal(await page.locator(".off-row").count(),2);
    await page.locator(".loading-actions").evaluate(node=>node.classList.remove("loading-actions"));
    await page.evaluate(()=>document.body.append(document.createElement("span")));
    await page.waitForSelector("body > .off-results");
    await save.waitFor({state:"visible"});
  });
}
test("discard during a checkpoint accepts the next share",async t=>{
  let inbox=share("old",["first"]), release, accepted;
  const page=await pageWithHost(t,async(op,...args)=>{
    if(op==="inbox")return ["ok",inbox];
    if(op==="accepted"){accepted=args[0];inbox=null;}
    if(op==="refs"){await new Promise(r=>{release=r;});return ["ok",[null]];}
    return ["ok",false];
  });
  await convertWebP(page);
  await page.waitForSelector(".loading-screen .danger");
  for(let i=0;i<200&&!release;i++)await new Promise(r=>setTimeout(r,25));
  assert.ok(release,"The conversion must have requested its checkpoint");
  await page.locator(".loading-screen .danger").click();
  await page.getByRole("button",{name:"Leave",exact:true}).click();release();
  await page.waitForSelector(".loading-screen",{state:"detached"});
  inbox=share("next",["second"]);await page.evaluate(()=>window.ConvertAndroid.inbox());
  await page.getByRole("button",{name:/Open shared files/}).click();
  await page.getByRole("button",{name:"Continue",exact:true}).click();
  await page.getByText("second.png",{exact:true}).first().waitFor();
  assert.equal(accepted,"next");
  await page.reload();await page.getByRole("button",{name:"Offline settings"}).waitFor();
  assert.equal(await page.getByRole("button",{name:"Recover last conversion"}).count(),0);
});
test("reselect two files with the same name and size in reverse order",async t=>{
  const page=await pageWithHost(t,()=>["ok",false]);
  await page.waitForFunction(()=>window.handlerDefs?.some(h=>h.name==="canvasToBlob"));
  const order=await page.evaluate(async()=>{
    const {restore}=await import("/ui/recovery.js");
    const files=[11,22].map(v=>new File([Uint8Array.of(v)],"photo.bmp"));
    const refs=await Promise.all(files.map(async f=>({name:f.name,size:f.size,
      sample:Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256",await f.arrayBuffer())),n=>n.toString(16).padStart(2,"0")).join("")})));
    const node={handler:"canvasToBlob",format:{}};
    const result=await restore({files:refs,from:node,to:node},files.reverse());
    return result.files.map(f=>f.bytes[0]);
  });
  assert.deepEqual(order,[11,22]);
});
test("large same-name inputs with identical edges retain their individual identities",async t=>{
  const page=await pageWithHost(t,()=>["ok",false]);
  await page.waitForFunction(()=>window.handlerDefs?.some(h=>h.name==="canvasToBlob"));
  const result=await page.evaluate(async()=>{
    const {checkpoint,restore,forget}=await import("/ui/recovery.js");
    const channel=new MessageChannel();
    channel.port1.onmessage=({data})=>{
      const [id,op]=JSON.parse(data);
      channel.port1.postMessage(JSON.stringify([id,"ok",op==="refs"?[null,null]:""]));
    };
    window.postMessage("convert-offline",location.origin,[channel.port2]);
    const files=[41,73].map(v=>{
      const bytes=new Uint8Array(150000);bytes[70000]=v;return {name:"clip.raw",bytes};
    });
    const node={handler:{name:"canvasToBlob"},format:{extension:"png"}};
    const job=await checkpoint("duplicate-inputs",files,node,node,{});
    const picked=files.map(f=>new File([f.bytes],f.name)).reverse();
    const restored=await restore(job,picked);
    for(const f of job.files)delete f.fullId;
    let legacyAmbiguous=false;
    try{await restore(job,picked);}catch(e){legacyAmbiguous=e.message.includes("older recovery record");}
    await forget(job.id);channel.port1.close();
    return [restored.files.map(f=>f.bytes[70000]),legacyAmbiguous];
  });
  assert.deepEqual(result,[[41,73],true]);
});
