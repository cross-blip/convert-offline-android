import {Zip,ZipPassThrough} from "fflate";
import {createTar} from "nanotar";
import {rpc,t,el,button} from "./bridge-api.js";
import {forget} from "./recovery.js";
function uniquePaths(files) {
  const used=new Set();
  return files.map(file=>{
    const path=[file.path,file.name].filter(Boolean).join("/").split(/[\\/]/).filter(x=>x&&x!=="."&&x!=="..").join("/") || "output";
    const dot=path.lastIndexOf("."),end=dot>path.lastIndexOf("/")?dot:path.length;
    let result=path;
    for(let i=1;used.has(result);i++)result=path.slice(0,end)+" ("+i+")"+path.slice(end);
    used.add(result);return result;
  });
}
function archive(files,names,mode) {
  if(mode==="tar")return new Blob([createTar(files.map((f,i)=>({name:names[i],data:f.bytes})))],{type:"application/x-tar"});
  if(files.length>65535||files.reduce((n,x)=>n+x.bytes.length,0)>0xfffe0000)throw Error(t("Use a folder or TAR for this size.","Bu boyut için klasör veya TAR seç."));
  const parts=[];const zip=new Zip((err,data)=>{if(err)throw err;parts.push(data);});
  files.forEach((f,i)=>{const entry=new ZipPassThrough(names[i]);zip.add(entry);entry.push(f.bytes,true);});zip.end();
  return new Blob(parts,{type:"application/zip"});
}
function encode(part) {
  return new Promise((resolve,reject)=>{
    const r=new FileReader();r.onerror=()=>reject(r.error);r.onload=()=>resolve(r.result.slice(r.result.indexOf(",")+1));
    r.readAsDataURL(part instanceof Blob?part:new Blob([part]));
  });
}
class Cancelled extends Error {}
async function expect(result, accepted="ok"){
  const r=await result;
  if(r.state==="cancelled")throw new Cancelled();
  if(r.state!==accepted)throw Error(t("Could not write the file. Check the destination and free space.","Dosya yazılamadı. Hedef klasörü ve boş alanı kontrol et."));
  return r.value;
}
async function write(data,name,folder,status,index,total) {
  const size=data instanceof Blob?data.size:data.byteLength;
  await expect(rpc("open",name,size,folder));
  try{
    const chunk=192*1024;
    let previous=-1;
    for(let i=0;i<size;i+=chunk){
      const part=data instanceof Blob?data.slice(i,i+chunk):data.subarray(i,i+chunk);
      await expect(rpc("chunk",await encode(part)));
      const pct=Math.floor(100*Math.min(i+chunk,size)/size);
      if(previous!==pct)status.textContent=t("Saving","Kaydediliyor")+" "+index+"/"+total+" · %"+pct;
      previous=pct;
    }
    return await expect(rpc("finish"),"saved");
  }catch(error){await rpc("abort").catch(()=>{});throw error;}
}
export class Results {
  constructor(files,job,defaultName){
    this.files=files;this.job=job;this.base=defaultName?.replace(/\.[^./]+$/,"")||"converted";
    this.names=uniquePaths(files);this.seen=new Map();this.folderId=null;this.records=[];this.complete=false;this.busy=false;
    this.panel=el("section",undefined,"off-results");this.panel.setAttribute("aria-label",t("Save results","Sonuçları kaydet"));
    this.controls=el("div",undefined,"off-actions");
    this.status=el("p");this.status.setAttribute("role","status");this.status.setAttribute("aria-live","polite");
    this.list=el("div",undefined,"off-files");
    this.controls.append(button(files.length===1?t("Save file","Dosyayı kaydet"):t("Save to one folder","Tek klasöre kaydet"),()=>this.save("files")));
    if(files.length>1){
      this.controls.append(button("ZIP",()=>this.save("zip")),button("TAR",()=>this.save("tar")));
    }
    this.panel.append(this.controls,this.status,this.list);
  }
  async launch(op,keys){
    try{await expect(rpc(op,keys));}catch{this.status.textContent=t("No compatible app could open this file.","Dosyayı açacak veya paylaşacak uygulama bulunamadı.");}
  }
  renderItems(){
    this.list.replaceChildren();
    for(const [key,name] of this.records){
      const row=el("div",undefined,"off-row");
      row.append(el("span",name),button(t("Open","Aç"),()=>this.launch("view",[key])),button(t("Share","Paylaş"),()=>this.launch("share",[key])));
      this.list.append(row);
    }
    if(this.records.length>1)this.list.append(button(t("Share all saved files","Kaydedilenlerin tümünü paylaş"),()=>this.launch("share",this.records.map(r=>r[0]))));
  }
  async save(mode){
    if(this.busy)return;
    this.busy=true;for(const b of this.controls.children)b.disabled=true;
    const folder=mode==="files"&&this.files.length>1;
    try{
      if(folder){
        this.status.textContent=t("Choose a destination folder.","Hedef klasörü seç.");
        const id=await expect(rpc("folder"));
        if(id!==this.folderId||this.seen.size===this.files.length){
          const previous=new Set(this.seen.values());
          this.records=this.records.filter(record=>!previous.has(record[0]));
          this.seen.clear();this.renderItems();
        }
        this.folderId=id;
      }
      if(mode==="files"){
        for(let i=0;i<this.files.length;i++){
          if(folder&&this.seen.has(i))continue;
          const f=this.files[i];const r=await write(f.blob||f.bytes,this.names[i].replaceAll("/","_"),folder,this.status,i+1,this.files.length);
          this.records.push(r);if(folder)this.seen.set(i,r[0]);this.renderItems();
        }
      }else{
        this.status.textContent=t("Preparing archive…","Arşiv hazırlanıyor…");
        const blob=archive(this.files,this.names,mode);
        this.records.push(await write(blob,this.base+"."+mode,false,this.status,1,1));this.renderItems();
      }
      this.complete=true;
      this.status.textContent=t("Saved","Kaydedildi")+" · "+(mode==="files"?this.files.length:1);
      if(this.job)await forget(this.job.id).catch(()=>{});
    }catch(error){
      this.status.textContent=(error instanceof Cancelled?t("Save cancelled. Results are still here.","Kaydetme iptal edildi. Sonuçlar burada."):error.message)
          +(folder&&this.seen.size?t(" Select the same folder to resume, or another folder to save all files there."," Aynı klasörü seçersen kaldığın yerden devam edilir. Başka klasörü seçersen tüm dosyalar oraya kaydedilir."):"");
    }finally{
      if(folder)await rpc("endFolder").catch(()=>{});
      this.busy=false;for(const b of this.controls.children)b.disabled=false;
    }
  }
}
