import labels from "./tr-labels.json";
import {tr,t,rpc,el,button,confirmAction} from "./bridge-api.js";
import {previous,forget,checkpoint,restore,pickSources} from "./recovery.js";
import {Results} from "./results.js";

document.documentElement.lang=tr?"tr":"en";
let engine,active=null,job=null,remembered=null,queued=null,running=false,bypass=false,restoring=false,ready=false,stamp=0;
let toolbar,banner,recoveryDialog,topStatus;
const sleep=ms=>new Promise(resolve=>setTimeout(resolve,ms));
function tell(text){if(topStatus){topStatus.hidden=false;topStatus.textContent=text;}}
function translate(text){
  const s=text.trim();
  if(Object.hasOwn(labels,s))return text.replace(s,labels[s]);
  let m;
  if((m=/^Converted (\d+) files?!$/.exec(s)))return m[1]+" dosya dönüştürüldü!";
  if((m=/^Converting…\s*(\d+)%$/.exec(s)))return "Dönüştürülüyor… %"+m[1];
  return text;
}
function localize(root){
  if(!tr||!root)return;
  if(root.nodeType===Node.TEXT_NODE){
    const parent=root.parentElement;
    if(!parent||parent.closest(".off-ui,.off-results,.off-dialog,pre,code,script,style,.conversion-logs,.format-card,.file-info,.conversion-action-files"))return;
    if(parent.closest("button,h1,h2,h3,h4,p,label,.upload-dropzone,.settings-panel,dialog,small,.loading-title")){
      const next=translate(root.data);if(next!==root.data)root.data=next;
    }
    return;
  }
  if(root.nodeType!==Node.ELEMENT_NODE||root.matches("script,style,.off-ui,.off-results,.off-dialog"))return;
  for(const key of ["aria-label","title","placeholder"]){
    const old=root.getAttribute(key);if(old&&Object.hasOwn(labels,old)&&labels[old]!==old)root.setAttribute(key,labels[old]);
  }
  for(const child of root.childNodes)localize(child);
}
function toolbarElements(){
  if(toolbar)return;
  toolbar=el("div",undefined,"off-ui off-tools");toolbar.append(button(t("Offline settings","Çevrimdışı ayarlar"),()=>rpc("settings")));
  banner=el("aside",undefined,"off-ui off-banner");banner.hidden=true;
  topStatus=el("p",undefined,"off-ui off-note");topStatus.setAttribute("role","status");topStatus.hidden=true;
  document.body.prepend(banner,topStatus);
}
// Read the current panel on each intentional tap. The engine owns its log entries.
function mountLogCopy(){
  const logs=document.querySelector(".loading-screen .conversion-logs-inline");
  if(!logs)return;
  const rows=()=>[...logs.querySelectorAll(".log-entry")];
  let controls=logs.previousElementSibling;
  if(!controls?.classList.contains("off-log-copy")){
    controls=el("div",undefined,"off-ui off-log-copy");
    const status=el("span");
    status.setAttribute("role","status");
    const copy=button(t("Copy log","Günlüğü kopyala"),async event=>{
      if(!event.isTrusted || !logs.isConnected)return;
      const snapshot=rows().map(row=>{
        const fields=[...row.children].map(field=>field.textContent.trim()).filter(Boolean);
        return fields.length?fields.join(" "):row.textContent.trim();
      }).filter(Boolean).join("\n");
      if(!snapshot)return;
      if(snapshot.length>131072){
        status.textContent=t("The log is too long to copy","Günlük kopyalamak için çok uzun");
        return;
      }
      try{
        const result=await rpc("copy-conversion-log",snapshot);
        status.textContent=result.state==="ok"?t("Log copied","Günlük kopyalandı"):
          result.state==="too-long"?t("The log is too long to copy","Günlük kopyalamak için çok uzun"):
          t("Could not copy the log","Günlük kopyalanamadı");
      }catch{
        status.textContent=t("Could not copy the log","Günlük kopyalanamadı");
      }
    });
    controls.append(copy,status);
    logs.before(controls);
  }
  controls.querySelector("button").disabled=!rows().length;
}
function mount(){
  toolbarElements();
  mountLogCopy();
  const header=document.querySelector(".upload-card-header,.conversion-header");
  if(header&&!header.contains(toolbar))header.append(toolbar);
  const area=document.querySelector(".loading-screen.state-done .loading-actions");
  if(active&&!recoveryDialog){
    const anchor=area||topStatus;
    if(active.panel.previousElementSibling!==anchor)anchor.after(active.panel);
    if(area)area.classList.add("off-has-results");
  }
}
function renderBanner(){
  if(!banner)return;banner.replaceChildren();banner.hidden=!queued&&!remembered;
  if(queued)banner.append(button(t("Open shared files","Paylaşılan dosyaları aç")+" ("+queued.files.length+")",()=>importInbox(true)));
  if(remembered)banner.append(button(t("Recover last conversion","Son dönüşümü kurtar"),showRecovery));
}
function ensureViewport(){
  const meta=document.querySelector("meta[name=viewport]");
  if(meta)meta.setAttribute("content","width=device-width, initial-scale=1.0");
}
async function removeJob(){
  const id=job?.id||remembered?.id; job=null;remembered=null;
  if(id)await forget(id).catch(()=>{});
  renderBanner();
}
function clearResults(){
  stamp++;running=false;active?.panel.remove();active=null;
  document.querySelectorAll(".off-has-results").forEach(e=>e.classList.remove("off-has-results"));
  rpc("clearSaved").catch(()=>{});
}
function allowClick(b){if(!b)return;bypass=true;try{b.click();}finally{bypass=false;}}
document.addEventListener("click",e=>{
  const b=e.target.closest?.("button");
  if(bypass||!b||!b.matches(".loading-screen .danger,.conversion-header .logo"))return;
  if(!active&&!running&&!job)return;
  const discard=()=>{clearResults();removeJob();allowClick(b);};
  if(!active?.busy&&(active?.complete||(!active&&!running))){discard();e.preventDefault();e.stopImmediatePropagation();return;}
  e.preventDefault();e.stopImmediatePropagation();
  if(!active?.busy)confirmAction(t("Leave this conversion and discard its unsaved work?","Kaydedilmemiş sonuçları ve bu işlemin kurtarma kaydını bırakmak istiyor musun?"),t("Leave","Geri dön"))
    .then(ok=>{if(ok)discard();});
},true);
function back(){
  const confirm=document.querySelector(".off-confirm[open]");if(confirm){confirm.close("");return true;}
  if(recoveryDialog){if(!running&&!active?.busy)recoveryDialog.querySelector(".off-close")?.click();return true;}
  const popup=document.querySelector("#popup[open]");if(popup){popup.querySelector("button")?.click();return true;}
  if(document.querySelector(".loading-download-menu")){window.dispatchEvent(new KeyboardEvent("keydown",{key:"Escape"}));return true;}
  if(active?.busy)return true;
  const btn=document.querySelector(".settings-panel-footer button")||document.querySelector(".loading-screen .danger")||
    document.querySelector(".category-toggle[aria-expanded=true],.search-clear")||
    document.querySelector("button[aria-label='Back'],button[aria-label='Geri']")||
    document.querySelector(".conversion-header .logo");
  if(btn){btn.click();return true;}return false;
}
async function syncInbox(){
  if(!ready)return;
  try{const r=await rpc("inbox");queued=r.value||null;renderBanner();
    if(queued&&document.querySelector("#uploadFile:enabled")&&!remembered&&!recoveryDialog)await importInbox(false);
  }catch(error){tell(error.message);}
}
let importing=false;
async function importInbox(explicit){
  if(importing||!queued)return;
  if(active?.busy||running){if(explicit)tell(t("Finish or cancel the current operation first.","Önce geçerli işlemi tamamla veya iptal et."));return;}
  importing=true;const group=queued;
  try{
    let field=document.querySelector("#uploadFile:enabled");
    if(!field||recoveryDialog){
      if(!explicit||!await confirmAction(t("Open the shared files and leave the current screen?","Mevcut ekrandan çıkıp paylaşılan dosyaları açmak istiyor musun?")))return;
      recoveryDialog?.close();clearResults();await removeJob();
      allowClick(document.querySelector(".loading-screen .danger"));await sleep(50);
      allowClick(document.querySelector(".conversion-header .logo"));
      for(let i=0;i<40&&!field;i++){await sleep(50);field=document.querySelector("#uploadFile:enabled");}
    }
    if(!field)return;
    const dt=new DataTransfer();let at=Date.now();
    for(const row of group.files){
      const r=await fetch("/input/"+encodeURIComponent(row.key));if(!r.ok)throw Error(t("File access expired. Share it again.","Dosya erişimi sona erdi. Dosyayı yeniden paylaş."));
      const blob=await r.blob();dt.items.add(new File([blob],row.name,{type:row.type||"",lastModified:at++}));
    }
    field.files=dt.files;field.dispatchEvent(new Event("change",{bubbles:true}));
    await rpc("accepted",group.id);if(queued?.id===group.id)queued=null;renderBanner();
  }catch(error){tell(error.message);}finally{importing=false;}
}
async function runConversion(files,from,to,options={}){
  const ticket=++stamp;running=true;active?.panel.remove();active=null;remembered=null;renderBanner();
  let localJob;
  try{
    job=null;
    try{
      const id=crypto.randomUUID();
      job={id};
      localJob=await checkpoint(id,files,from,to,options.settings);
    }
    catch{
      if(ticket===stamp)tell(t("This conversion could not be checkpointed.","Bu işlem için kurtarma kaydı oluşturulamadı."));
    }
    if(ticket!==stamp||options.abort?.aborted)return null;
    await rpc("clearSaved");
    if(ticket!==stamp||options.abort?.aborted)return null;
    const result=await engine(files,from,to,options);
    if(result?.files?.length&&ticket===stamp){active=new Results(result.files,localJob,files[0]?.name);mount();}
    return result;
  }finally{if(ticket===stamp)running=false;}
}
function showRecovery(){
  if(!remembered||recoveryDialog||running||active?.busy)return;
  const record=remembered;
  const d=el("dialog",undefined,"off-dialog");recoveryDialog=d;
  const title=el("h2",t("Recover conversion","Dönüşümü kurtar"));
  const detail=el("p",record.files.map(f=>f.name).join(", ")+" → "+record.format);
  const message=el("p",t("Restart with the same files, format and settings.","Aynı dosyalar, biçim ve ayarlarla baştan çalıştırılır."));message.setAttribute("role","status");
  const controls=el("div",undefined,"off-actions");
  const close=button(t("Close","Kapat"),async()=>{
    if(running||active?.busy)return;
    if(active&&!active.complete&&!await confirmAction(t("Leave the results? The recovery record will remain.","Sonuç ekranından çıkılsın mı? Kurtarma kaydı saklanacak.")))return;
    if(active?.complete){remembered=null;job=null;}
    active?.panel.remove();active=null;d.close();renderBanner();
  });close.className="off-close";
  const discard=button(t("Forget","Kaydı sil"),async()=>{if(running||active?.busy)return;await forget(record.id);remembered=null;job=null;d.close();renderBanner();});
  const start=button(t("Restart conversion","Yeniden dönüştür"),()=>retry(false));
  let needsFiles=false;
  async function retry(){
    if(restoring)return;restoring=true;running=true;start.disabled=true;discard.disabled=true;
    try{
      let picked=null;if(needsFiles){picked=await pickSources();if(!picked.length)return;}
      const args=await restore(record,picked);
      if(!args){needsFiles=true;start.textContent=t("Select original files","Kaynak dosyaları seç");message.textContent=t("Access to the original files is needed.","Kaynak dosyalara yeniden erişim gerekiyor.");return;}
      message.textContent=t("Converting…","Dönüştürülüyor…");
      const r=await engine(args.files,args.from,args.to,{settings:args.settings});
      if(!r?.files?.length)throw Error(t("Conversion failed.","Dönüştürme başarısız oldu."));
      job=record;active=new Results(r.files,record,args.files[0].name);d.insertBefore(active.panel,controls);
      start.hidden=true;discard.hidden=true;message.textContent=t("Conversion complete","Dönüştürme tamamlandı");
    }catch(e){message.textContent=e.message;}finally{running=false;restoring=false;start.disabled=false;discard.disabled=false;}
  }
  controls.append(start,discard,close);d.append(title,detail,message,controls);
  d.oncancel=e=>{e.preventDefault();close.click();};
  d.onclose=()=>{recoveryDialog=null;d.remove();};document.body.append(d);d.showModal();
}
function readyInput(){return document.querySelector("#uploadFile:enabled")&&window.handlerDefs?.length&&typeof window.tryConvertByTraversing==="function";}
async function probe(preferred,bytes,from,to,offset,signature){
  const candidates=window.handlerDefs.filter(h=>
    h.supportedFormats?.some(f=>f.extension===from&&f.from)&&h.supportedFormats.some(f=>f.extension===to&&f.to));
  const handler=candidates.find(h=>h.name===preferred)||candidates[0];
  if(!handler)throw Error("Missing converter: "+from+" → "+to);
  const src=handler.supportedFormats.find(f=>f.extension===from&&f.from);
  const dst=handler.supportedFormats.find(f=>f.extension===to&&f.to);
  const result=await engine([{name:"probe."+from,bytes}],{format:src,handler},{format:dst,handler},{});
  const output=result?.files?.[0]?.bytes;
  if(!output||String.fromCharCode(...output.subarray(offset,offset+signature.length))!==signature)
    throw Error("Conversion check failed: "+from+" → "+to);
}
async function smoke(){
  const c=document.createElement("canvas");c.width=c.height=3;c.getContext("2d").fillRect(0,0,3,3);
  const pic=await new Promise(res=>c.toBlob(res));const bytes=new Uint8Array(await pic.arrayBuffer());
  await probe("canvasToBlob",bytes,"png","webp",8,"WEBP");
  // 16 silent mono PCM samples in a standard RIFF/WAVE container.
  const wav=Uint8Array.from(atob("UklGRkQAAABXQVZFZm10IBAAAAABAAEAQB8AAIA+AAACABAAZGF0YSAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=="),c=>c.charCodeAt(0));
  await probe("FFmpeg",wav,"wav","flac",0,"fLaC");
  if(!toolbar?.isConnected)throw Error("Missing Android controls");
}
async function init(){
  if(!readyInput())return;
  clearInterval(wait);engine=window.tryConvertByTraversing;
  try{
    const hello=await rpc("hello");
    if(hello.value===true)await smoke();
    window.tryConvertByTraversing=runConversion;
    try{
      remembered=await previous();
      await rpc("reconcile",remembered?.id||"");
    }catch{remembered=null;}
    ready=true;renderBanner();
    await rpc("ready");await syncInbox();
  }catch(e){tell(e.message);rpc("incompatible").catch(()=>{});}
}
window.ConvertAndroid={back,inbox:syncInbox};
let wait;
document.addEventListener("DOMContentLoaded",()=>{
  ensureViewport();mount();localize(document.body);
  const ob=new MutationObserver(records=>{
    for(const r of records){
      if(r.type==="characterData"||r.type==="attributes")localize(r.target);
      else for(const n of r.addedNodes)localize(n);
    }
    mount();
  });
  ob.observe(document.body,{subtree:true,childList:true,characterData:true,attributes:true,attributeFilter:["placeholder","aria-label","title"]});
  wait=setInterval(init,150);init();
});
