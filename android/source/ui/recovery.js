import {rpc,t} from "./bridge-api.js";
const MAX_COPY = 64 * 1024 * 1024;
const EDGE = 65536;
let opened;
let pending=Promise.resolve();
// A discarded checkpoint must finish before its deletion and the next checkpoint.
function ordered(action){
  const result=pending.then(action);
  pending=result.catch(()=>{});
  return result;
}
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
export function forget(expected){
  return ordered(async()=>{
    try{
      await store("readwrite",s=>{
        const r=s.get("last"); r.onsuccess=()=>{if(r.result?.id===expected)s.delete("last");};
      });
    }finally{await rpc("forget",expected).catch(()=>{});}
  });
}
async function digest(data){
  const hash=new Uint8Array(await crypto.subtle.digest("SHA-256",data));
  return Array.from(hash,b=>b.toString(16).padStart(2,"0")).join("");
}
async function sample(blob){
  const edges=blob.size<=2*EDGE?blob:new Blob([blob.slice(0,EDGE),blob.slice(-EDGE)]);
  return digest(await edges.arrayBuffer());
}
// Only same-name, same-size inputs need this stronger identity. Bound peak memory for videos.
async function wholeFileId(source){
  const chunk=1024*1024;
  const size=source instanceof Blob?source.size:source.byteLength;
  const hashes=new Uint8Array(32*Math.ceil(size/chunk));
  for(let i=0;i<size;i+=chunk){
    const bytes=source instanceof Blob?await source.slice(i,i+chunk).arrayBuffer():source.subarray(i,i+chunk);
    hashes.set(new Uint8Array(await crypto.subtle.digest("SHA-256",bytes)),32*(i/chunk));
  }
  return digest(hashes);
}
function nodeSpec(n){return {handler:n.handler.name,format:n.format};}
export function checkpoint(id,files,from,to,settings){
  return ordered(async()=>{
    try{return await saveCheckpoint(id,files,from,to,settings);}
    catch(error){await rpc("forget",id).catch(()=>{});throw error;}
  });
}
async function saveCheckpoint(id,files,from,to,settings){
  const list=files.map(f=>({name:f.name,size:f.bytes.byteLength}));
  const keysByName=list.map(f=>JSON.stringify([f.name,f.size]));
  const counts=new Map();
  for(const key of keysByName)counts.set(key,(counts.get(key)||0)+1);
  let keys=[];
  try {const r=await rpc("refs",list,id);if(r.state==="ok")keys=r.value;}catch{}
  const job={id,from:nodeSpec(from),to:nodeSpec(to),settings:settings||{},files:[],format:to.format.extension||to.format.format};
  const bytesToCopy=list.reduce((n,f,i)=>n+(keys[i]?0:f.size),0);
  for(let i=0;i<files.length;i++){
    const file=files[i];
    const copy=!keys[i]&&bytesToCopy<=MAX_COPY?new Blob([file.bytes]):null;
    const size=list[i].size;
    // For ordinary large files, copy just the edges into the recovery fingerprint.
    const edges=copy||(size<=2*EDGE?new Blob([file.bytes]):new Blob([file.bytes.subarray(0,EDGE),file.bytes.subarray(-EDGE)]));
    const ref={...list[i],path:file.path,key:keys[i]||null,copy,sample:await sample(edges)};
    if(size>2*EDGE&&counts.get(keysByName[i])>1)ref.fullId=await wholeFileId(file.bytes);
    job.files.push(ref);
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
  const remaining=selected?new Set(selected):null;
  const samples=new Map(), fullIds=new Map();
  function fingerprint(file,cache,compute){
    if(!cache.has(file))cache.set(file,compute(file));
    return cache.get(file);
  }
  for(const ref of job.files){
    let data=ref.copy;
    if(remaining){
      const matches=[];
      for(const file of remaining){
        if(file.name!==ref.name||file.size!==ref.size)continue;
        if(await fingerprint(file,samples,sample)!==ref.sample)continue;
        if(ref.fullId&&await fingerprint(file,fullIds,wholeFileId)!==ref.fullId)continue;
        matches.push(file);
      }
      if(!matches.length)throw Error(t("Select the same original files.","Aynı kaynak dosyaları seç."));
      if(matches.length>1&&!ref.fullId&&ref.size>2*EDGE){
        const ids=await Promise.all(matches.map(f=>fingerprint(f,fullIds,wholeFileId)));
        if(new Set(ids).size>1)throw Error(t("This older recovery record cannot distinguish these files. Start a new conversion.","Bu eski kurtarma kaydı dosyaları ayırt edemiyor. Yeni bir dönüşüm başlat."));
      }
      data=matches[0];remaining.delete(data);
    }else if(!data&&ref.key){
      try{const r=await fetch("/input/"+encodeURIComponent(ref.key));if(r.ok)data=await r.blob();}catch{}
    }
    if(!data)return null;
    if(!remaining&&(data.size!==ref.size||await sample(data)!==ref.sample||
        (ref.fullId&&await wholeFileId(data)!==ref.fullId)))return null;
    const bytes=new Uint8Array(await data.arrayBuffer());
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
