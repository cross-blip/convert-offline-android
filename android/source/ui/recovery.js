import {rpc,t} from "./bridge-api.js";
const MAX_COPY = 64 * 1024 * 1024;
let opened;
function database(){
  if(!opened)opened=new Promise((resolve,reject)=>{
    const r=indexedDB.open("convert-android-sessions",1);
    r.onupgradeneeded=()=>r.result.createObjectStore("work");
    r.onsuccess=()=>resolve(r.result);r.onerror=()=>reject(r.error);
  });
  return opened;
}
async function store(mode,change){
  const db=await database();
  return new Promise((resolve,reject)=>{
    const tx=db.transaction("work",mode);const request=change(tx.objectStore("work"));
    tx.oncomplete=()=>resolve(request?.result);tx.onerror=tx.onabort=()=>reject(tx.error);
  });
}
export const previous = () => store("readonly",s=>s.get("last"));
export async function forget(expected){
  await store("readwrite",s=>{
    const r=s.get("last"); r.onsuccess=()=>{if(!expected || r.result?.id===expected)s.delete("last");};
  });
  if(expected)await rpc("forget",expected).catch(()=>{});
}
async function sample(bytes){
  const slice=65536;
  const ends=bytes.length<=slice*2?bytes:new Uint8Array([...bytes.subarray(0,slice),...bytes.subarray(-slice)]);
  const hash=new Uint8Array(await crypto.subtle.digest("SHA-256",ends));
  return Array.from(hash,b=>b.toString(16).padStart(2,"0")).join("");
}
function nodeSpec(n){return {handler:n.handler.name,format:n.format};}
export async function checkpoint(files,from,to,settings){
  const list=files.map(f=>({name:f.name,size:f.bytes.byteLength}));
  const id=crypto.randomUUID();
  let keys=[];
  try {const r=await rpc("refs",list,id);if(r.state==="ok")keys=r.value;}catch{}
  const job={id,from:nodeSpec(from),to:nodeSpec(to),settings:settings||{},files:[],format:to.format.extension||to.format.format};
  const bytesToCopy=list.reduce((n,f,i)=>n+(keys[i]?0:f.size),0);
  for(let i=0;i<files.length;i++){
    const file=files[i];
    const copy=!keys[i]&&bytesToCopy<=MAX_COPY?new Blob([file.bytes]):null;
    job.files.push({...list[i],path:file.path,key:keys[i]||null,copy,sample:await sample(file.bytes)});
  }
  try{await store("readwrite",s=>s.put(job,"last"));}
  catch(error){
    if(!job.files.some(f=>f.copy))throw error;
    for(const f of job.files)f.copy=null;
    await store("readwrite",s=>s.put(job,"last"));
  }
  return job;
}
function pick(){
  return new Promise(resolve=>{
    const input=document.createElement("input");input.type="file";input.multiple=true;input.hidden=true;
    input.onchange=()=>{const selected=Array.from(input.files);input.remove();resolve(selected);};
    input.oncancel=()=>{input.remove();resolve([]);};
    document.body.append(input);input.click();
  });
}
export async function restore(job,selected){
  const files=[];
  for(const ref of job.files){
    let data=ref.copy;
    if(selected){
      data=selected.find(f=>f.name===ref.name&&f.size===ref.size);
      if(!data)throw Error(t("Select the same original files.","Aynı kaynak dosyaları seç."));
    }else if(!data&&ref.key){
      try{const r=await fetch("/input/"+encodeURIComponent(ref.key));if(r.ok)data=await r.blob();}catch{}
    }
    if(!data)return null;
    const bytes=new Uint8Array(await data.arrayBuffer());
    if(bytes.length!==ref.size || await sample(bytes)!==ref.sample){
      if(!selected)return null;
      throw Error(t("This file has changed.","Seçilen dosyanın içeriği değişmiş."));
    }
    files.push({name:ref.name,path:ref.path,bytes});
  }
  const node=spec=>{
    const handler=window.handlerDefs.find(h=>h.name===spec.handler);
    if(!handler)throw Error(t("The required converter is unavailable.","Bu işlemde kullanılan dönüştürücü bulunamadı."));
    return {format:spec.format,handler};
  };
  return {files,from:node(job.from),to:node(job.to),settings:job.settings};
}
export const pickSources=pick;
