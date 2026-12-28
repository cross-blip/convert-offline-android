/* These data and raster adapters are compiled into the native executable. */
const {Bitmap} = require("pureimage/dist/bitmap.js");
const {registerFont} = require("pureimage/dist/text.js");

const {TextEncoder, TextDecoder} = require("text-encoding");

globalThis.TextEncoder = TextEncoder;
globalThis.TextDecoder = TextDecoder;
const urlState = require("whatwg-url/lib/url-state-machine.js");
class URL {
    constructor(input,base) {
        const parsed=urlState.parseURL(String(input),base===undefined?{}:{baseURL:urlState.parseURL(String(base))});
        if(!parsed)throw TypeError("Invalid URL");
        this.href=urlState.serializeURL(parsed);
        this.protocol=parsed.scheme+":";
        this.host=parsed.host===null?"":urlState.serializeHost(parsed.host)+(parsed.port===null?"":":"+parsed.port);
        this.pathname=urlState.serializePath(parsed);
        this.search=parsed.query===null?"":"?"+parsed.query;
        this.hash=parsed.fragment===null?"":"#"+parsed.fragment;
    }
    static canParse(input,base) {
        try {new URL(input,base);return true;}
        catch(error) {if(error instanceof TypeError)return false;throw error;}
    }
    toString(){return this.href;}
}
globalThis.URL=URL;
globalThis.Headers=class{constructor(values={}){this.values=values;}get(key){return this.values[key]||null;}};
globalThis.Request=class{constructor(url,options={}){this.url=String(url);Object.assign(this,options);this.headers=this.headers||new Headers();}};
URL.createObjectURL=blob=>"data:"+(blob.type||"application/octet-stream")+";base64,"+blob.data.toBase64();
URL.revokeObjectURL=()=>{};
globalThis.fetch=async input=>{
    const address=typeof input==="object" && input.url?String(input.url):String(input);
    if(address.startsWith("data:")){
        const cut=address.indexOf(",");if(cut<5)throw Error("Invalid data URL");
        const header=address.slice(5,cut),payload=address.slice(cut+1);
        const data=/;base64$/i.test(header)?b64bytes(payload,false):new TextEncoder().encode(decodeURIComponent(payload));
        return {ok:true,status:200,headers:new Headers(),bytes:async()=>data,arrayBuffer:async()=>data.buffer,text:async()=>new TextDecoder().decode(data),
            blob:async()=>new Blob([data],{type:header.split(";")[0]})};
    }
    const parsed=new URL(address,"file:///assets/");
    if(parsed.protocol!=="file:"||!/^\/assets\/[A-Za-z0-9_.-]+$/.test(parsed.pathname))throw Error("Unknown packaged asset");
    const data=new Uint8Array(siteAsset(parsed.pathname.slice(8)));
    return {ok:true,status:200,headers:new Headers(),bytes:async()=>data,arrayBuffer:async()=>data.buffer,text:async()=>new TextDecoder().decode(data),blob:async()=>new Blob([data])};
};
globalThis.self = globalThis;
globalThis.window = undefined;
globalThis.navigator = {userAgent:"Android Convert Offline",language:"en-US"};
globalThis.Intl = {
    NumberFormat: class {
        constructor(locale,opts={}) {
            this.format=value=>{
                const n=Number(value);
                if(!Number.isFinite(n))return String(n);
                const s=n.toFixed(opts.maximumFractionDigits===undefined?3:opts.maximumFractionDigits);
                return s.includes(".")?s.replace(/0+$/,"").replace(/\.$/,""):s;
            };
        }
    },
    Collator: class {
        constructor(locale,opts={}) {
            this.compare=(a,b)=>{
                const x=String(a).match(/\d+|\D+/g)||[],y=String(b).match(/\d+|\D+/g)||[];
                for(let i=0;i<Math.min(x.length,y.length);i++){
                    const first=x[i],second=y[i];
                    if(opts.numeric && /^\d/.test(first) && /^\d/.test(second)) {
                        const diff=Number(first)-Number(second);if(diff)return diff;
                    }else if(first!==second)return first<second?-1:1;
                }
                return x.length-y.length;
            };
        }
    }
};
// Frame-scoped data workers use the iterator helpers defined by ECMAScript.
const iterProto=Object.getPrototypeOf(Object.getPrototypeOf(new Map().entries()));
if (!iterProto.map) {
    iterProto.map=function*(fn){let index=0;for(const v of this)yield fn(v,index++);};
    iterProto.filter=function*(fn){let index=0;for(const v of this)if(fn(v,index++))yield v;};
    iterProto.toArray=function(){return Array.from(this);};
}

globalThis.performance={now:()=>Date.now()};
globalThis.XMLHttpRequest=class {
    open(method,url){if(method!=="GET")throw Error("Local asset reads require GET");this.url=url;}
    setRequestHeader(){}
    abort(){this.aborted=true;if(this.onabort)this.onabort();}
    send(){Promise.resolve().then(async()=>{
        if(this.aborted)return;
        try{
            const r=await fetch(this.url);this.status=r.status;
            this.response=this.responseType==="arraybuffer"?await r.arrayBuffer():this.responseType==="blob"?await r.blob():await r.text();
            if(typeof this.response==="string")this.responseText=this.response;
            if(this.onload)this.onload();
        }catch(e){this.status=404;if(this.onerror)this.onerror(e);}
    });}
};
globalThis.FileReader=class {
    constructor(){this.listeners={};}
    addEventListener(kind,fn){(this.listeners[kind]||(this.listeners[kind]=new Set())).add(fn);}
    removeEventListener(kind,fn){if(this.listeners[kind])this.listeners[kind].delete(fn);}
    dispatch(kind){const e={target:this,type:kind};if(this["on"+kind])this["on"+kind](e);for(const f of this.listeners[kind]||[])f.call(this,e);}

    readAsDataURL(b){this.load(b,async x=>"data:"+(x.type||"application/octet-stream")+";base64,"+(await x.bytes()).toBase64());}
    readAsArrayBuffer(b){this.load(b,x=>x.arrayBuffer());}
    readAsText(b){this.load(b,x=>x.text());}
    async load(blob,get){try{this.result=await get(blob);this.dispatch("load");this.dispatch("loadend");}catch(e){this.error=e;this.dispatch("error");this.dispatch("loadend");}}
};
const fontFaces=new Map();
globalThis.FontFace=class{constructor(family,src){this.family=family;this.src=src;}async load(){fontFaces.set(this.family,registerFont(this.family,this.family).loadSync());return this;}};
globalThis.fonts=new Set();

globalThis.console = {log(){}, info(){}, debug(){}, warn(){}, error(){}};
globalThis.structuredClone = value => JSON.parse(JSON.stringify(value));
// Advance the worker event loop after runnable promise callbacks have finished.
const pendingTimers=new Map();
let timerId=0,virtualNow=0;
globalThis.setTimeout=(fn,delay=0,...args)=>{
    const id=++timerId;
    pendingTimers.set(id,{due:virtualNow+Math.max(0,Number(delay)||0),fn:()=>fn(...args)});
    return id;
};
globalThis.clearTimeout=id=>pendingTimers.delete(id);
globalThis.setImmediate=(fn,...args)=>setTimeout(fn,0,...args);
globalThis.clearImmediate=clearTimeout;
globalThis.requestAnimationFrame=fn=>setTimeout(()=>fn(performance.now()),16);
globalThis.cancelAnimationFrame=clearTimeout;
globalThis.siteNextTask=()=>{
    let next=null,key;
    for(const [id,item] of pendingTimers)if(!next||item.due<next.due){next=item;key=id;}
    if(!next)return false;
    pendingTimers.delete(key);virtualNow=next.due;next.fn();return true;
};
if (!Array.prototype.at) {
    const at = function(i) { return this[i < 0 ? this.length + i : i]; };
    Array.prototype.at=at; String.prototype.at=at; Object.getPrototypeOf(Uint8Array.prototype).at=at;
}
if (!Array.prototype.toSorted)Array.prototype.toSorted=function(fn){return this.slice().sort(fn);};
if (!Array.prototype.toReversed)Array.prototype.toReversed=function(){return this.slice().reverse();};
if (!Object.hasOwn) Object.hasOwn=(o,k)=>Object.prototype.hasOwnProperty.call(o,k);
if (!Object.groupBy) Object.groupBy=(items, key)=>{
    const result=Object.create(null); let i=0;
    for(const item of items){const k=key(item,i++);(result[k]||(result[k]=[])).push(item);}
    return result;
};
const base64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
function b64bytes(input, url) {
    const str = String(input).replace(/\s/g,"").replace(url?/-/g:/$^/g,"+").replace(url?/_/g:/$^/g,"/");
    if (!/^[A-Za-z0-9+/]*={0,2}$/.test(str) || str.replace(/=+$/,"").length%4 === 1) throw Error("Invalid base64");
    const bytes=[]; let acc=0,bits=0;
    for(const c of str.replace(/=+$/,"")) { acc=(acc<<6)|base64.indexOf(c); bits+=6;if(bits>=8){bits-=8;bytes.push((acc>>>bits)&255);} }
    return Uint8Array.from(bytes);
}
Uint8Array.fromBase64=(s,o={})=>b64bytes(s,o.alphabet==="base64url");
Uint8Array.prototype.toBase64=function(o={}) {
    let str="";for(let i=0;i<this.length;i+=3){const n=(this[i]<<16)|((this[i+1]||0)<<8)|(this[i+2]||0);
    str+=base64[n>>>18]+base64[(n>>>12)&63]+(i+1<this.length?base64[(n>>>6)&63]:"=")+(i+2<this.length?base64[n&63]:"=");}
    if(o.alphabet==="base64url")str=str.replace(/\+/g,"-").replace(/\//g,"_");
    return o.omitPadding?str.replace(/=+$/,""):str;
};
globalThis.btoa=s=>Uint8Array.from(s,c=>c.charCodeAt(0)).toBase64();
globalThis.atob=s=>Array.from(b64bytes(s,false),c=>String.fromCharCode(c)).join("");
function bytes(part) {
    if (part instanceof Blob) return part.data;
    if (part instanceof ArrayBuffer) return new Uint8Array(part);
    if (ArrayBuffer.isView(part)) return new Uint8Array(part.buffer,part.byteOffset,part.byteLength);
    return new TextEncoder().encode(String(part));
}
class Blob {
    constructor(parts=[],options={}) {
        const blocks=parts.map(bytes);
        this.size=blocks.reduce((a,b)=>a+b.byteLength,0);
        this.data=new Uint8Array(this.size);let offset=0;
        for(const block of blocks){this.data.set(block,offset);offset+=block.byteLength;}
        this.type=options.type||"";
    }
    async arrayBuffer(){return this.data.slice().buffer;}
    async bytes(){return this.data.slice();}
    async text(){return new TextDecoder().decode(this.data);}
    slice(a,b,type=""){return new Blob([this.data.slice(a,b)],{type});}
}
globalThis.Blob=Blob;
globalThis.File=class extends Blob{constructor(parts,name,options={}){super(parts,options);this.name=name;}};
globalThis.ImageData=class {
    constructor(data,w,h){if(typeof data==="number"){h=w;w=data;data=new Uint8ClampedArray(w*h*4);}
        this.data=data;this.width=w;this.height=h===undefined?data.length/(w*4):h;}
};
function size(w,h) {
    if (!Number.isFinite(w)||!Number.isFinite(h)||w<0||h<0||w*h>33554432) throw Error("Invalid canvas dimensions");
}
let haveFont=false;
class Canvas {
    constructor(w,h){this.reset(w,h);}
    reset(w,h){size(w,h);this.bitmap=new Bitmap(w,h);this.bitmap.data.fill(0);}
    get width(){return this.bitmap.width;} set width(w){this.reset(w,this.height);}
    get height(){return this.bitmap.height;} set height(h){this.reset(this.width,h);}
    getContext(type){
        if(type!=="2d")return null;
        if(!this.ctx){
            const canvas=this;
            this.ctx=new Proxy({}, {
                get(_,key){
                    const ctx=canvas.bitmap.getContext("2d");
                    if(key==="canvas")return canvas;
                    if(key==="createImageData")return (w,h)=>new ImageData(w,h);
                    if(key==="getImageData")return (x,y,w,h)=>{
                        size(w,h);const image=new ImageData(w,h), bmp=canvas.bitmap;
                        for(let row=0;row<h;row++) {
                            if(row+y<0||row+y>=bmp.height)continue;
                            const left=Math.max(0,x),right=Math.min(bmp.width,x+w);
                            if(left<right)image.data.set(bmp.data.subarray(4*((y+row)*bmp.width+left),4*((y+row)*bmp.width+right)),4*(row*w+left-x));
                        }return image;
                    };
                    if(key==="putImageData")return (image,x,y)=>{
                        const bmp=canvas.bitmap;
                        for(let row=0;row<image.height;row++){
                            if(y+row<0||y+row>=bmp.height)continue;
                            const left=Math.max(0,x),right=Math.min(bmp.width,x+image.width);
                            if(left<right)bmp.data.set(image.data.subarray(4*(row*image.width+left-x),4*(row*image.width+right-x)),4*((row+y)*bmp.width+left));
                        }
                    };
                    if(key==="drawImage")return (im,...args)=>ctx.drawImage(im.bitmap||im,...args);
                    if(key==="fillText"||key==="strokeText"||key==="measureText") {
                        if(!haveFont){fontFaces.set("ConvertSans",registerFont("default","ConvertSans").loadSync());haveFont=true;}
                        const font=ctx.font, match=String(font).match(/([0-9.]+)(px|pt)/i);
                        const points=match?Number(match[1])*(match[2].toLowerCase()==="pt"?4/3:1):16;
                        const family=/bravura/i.test(font)?"Bravura":/academico/i.test(font)?"Academico":"ConvertSans";
                        ctx.font=points+"px "+family;
                        if(key==="measureText")return text=>{
                            try{
                                const width=ctx.measureText(text).width,face=fontFaces.get(family)||fontFaces.get("ConvertSans");
                                const em=points/face.font.unitsPerEm;
                                const bounds={x1:Infinity,y1:Infinity,x2:-Infinity,y2:-Infinity};
                                face.font.forEachGlyph(String(text),0,0,points,{},(g,x,y)=>{
                                    const m=g.getMetrics();
                                    bounds.x1=Math.min(bounds.x1,x+m.xMin*em);bounds.x2=Math.max(bounds.x2,x+m.xMax*em);
                                    bounds.y1=Math.min(bounds.y1,y-m.yMax*em);bounds.y2=Math.max(bounds.y2,y-m.yMin*em);
                                });
                                if(!Number.isFinite(bounds.x1))bounds.x1=bounds.x2=bounds.y1=bounds.y2=0;
                                return {width,actualBoundingBoxLeft:-bounds.x1,actualBoundingBoxRight:bounds.x2,
                                    actualBoundingBoxAscent:-bounds.y1,actualBoundingBoxDescent:bounds.y2,
                                    fontBoundingBoxAscent:face.font.ascender*em,fontBoundingBoxDescent:-face.font.descender*em,
                                    emHeightAscent:face.font.ascender*em,emHeightDescent:-face.font.descender*em};
                            }finally{ctx.font=font;}
                        };
                        return (...args)=>{try{return ctx[key](...args);}finally{ctx.font=font;}};
                    }
                    return typeof ctx[key]==="function"?ctx[key].bind(ctx):ctx[key];
                },
                set(_,key,value){canvas.bitmap.getContext("2d")[key]=value;return true;}
            });
        }
        return this.ctx;
    }
    async convertToBlob({type="image/png",quality=0.92}={}){
        const buffer=siteEncode(this.bitmap.data.buffer,this.width,this.height,type,quality);
        return new Blob([buffer],{type});
    }
    close(){}
}
globalThis.OffscreenCanvas=Canvas;
globalThis.createImageBitmap=async blob=>{
    const b=new Uint8Array(siteDecode((await blob.arrayBuffer())));
    const header=new DataView(b.buffer);const canvas=new Canvas(header.getUint32(0,true),header.getUint32(4,true));
    canvas.bitmap.data.set(b.subarray(8));return canvas;
};
globalThis.siteStart=async factories=>{
    try {
        const job=JSON.parse(siteMeta());
        if(job.handler==="turbowarp") {
            globalThis.addEventListener=()=>{};globalThis.removeEventListener=()=>{};
            globalThis.window=globalThis;
        }
        const h=new (factories[job.handler]())();
        if(h.name!==job.handler)throw Error("Converter selection mismatch: expected "+job.handler+", got "+h.name);
        await h.init();
        const pick=(id,side,format)=>h.supportedFormats.find(f=>f[side]&&f.internal===id&&(!format||f.format===format));
        const from=pick(job.from,"from",job.fromId),to=pick(job.to,"to",job.toId);
        if(!from||!to)throw Error(h.name+" does not support "+job.from+" -> "+job.to);
        const files=job.files.map((f,i)=>({...f,bytes:new Uint8Array(siteRead(i))}));
        const ctx={options:job.options||{},checkpoint:async()=>{},progress(){},log(){},reportProgress(){},updateProgress(){},
            setProgress(){},signal:{aborted:false,addEventListener(){},removeEventListener(){},throwIfAborted(){}}};
        let results;
        if(job.handler==="epub")results=nativeBook(files);
        else if(job.handler==="font" && to.internal==="otf" && ["otf","ttf","woff"].includes(from.internal))
            results=await nativeFont(h,files,from,to,ctx);
        else results=await h.doConvert(files,from,to,ctx);
        if(!Array.isArray(results)||!results.length)throw Error("No converted files");
        const names=[];
        for(const [i,f] of results.entries()){
            if(!f||typeof f.name!=="string"||!ArrayBuffer.isView(f.bytes))throw Error("Invalid converter output");
            const data=f.bytes;siteWrite(i,data.buffer,data.byteOffset,data.byteLength);
            names.push({name:f.name,path:f.path||""});
        }
        siteFinish(JSON.stringify(names));
    }catch(e){siteFail(String(e)+(e&&e.stack?"\n"+e.stack:""));}
};

globalThis.siteSlidePages=require("./slides.cjs").pages;
