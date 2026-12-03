const {unzlibSync} = require("fflate");
const layout = ["GDEF","GSUB","GPOS","BASE","JSTF","kern"];
function tables(bytes) {
    const dv=new DataView(bytes.buffer,bytes.byteOffset,bytes.byteLength);
    const tag=offset=>String.fromCharCode(...bytes.subarray(offset,offset+4));
    const woff=tag(0)==="wOFF";
    if(!woff && !["OTTO","true","\u0000\u0001\u0000\u0000"].includes(tag(0)))throw Error("Unsupported font signature");
    const count=dv.getUint16(woff?12:4), first=woff?44:12, stride=woff?20:16;
    if(first+stride*count>bytes.length)throw Error("Invalid font table directory");
    const data=new Map();
    for(let i=0;i<count;i++){
        const p=first+i*stride,key=tag(p),off=dv.getUint32(p+(woff?4:8)),len=dv.getUint32(p+(woff?8:12));
        if(off>bytes.length || len>bytes.length-off)throw Error("Invalid font table bounds");
        const packed=bytes.subarray(off,off+len),size=woff?dv.getUint32(p+12):len;
        const value=woff && len<size?unzlibSync(packed):packed;
        if(value.length!==size)throw Error("Incorrect font table size");
        data.set(key,value);
    }
    return {signature:dv.getUint32(woff?4:0),data};
}
function checksum(bytes) {
    let sum=0;
    for(let i=0;i<bytes.length;i+=4)
        sum=(sum+((bytes[i]<<24)|((bytes[i+1]||0)<<16)|((bytes[i+2]||0)<<8)|(bytes[i+3]||0)))>>>0;
    return sum;
}
function encode(font) {
    const tags=Array.from(font.data.keys()).sort(),count=tags.length;
    const size=12+16*count+tags.reduce((n,key)=>n+Math.ceil(font.data.get(key).length/4)*4,0);
    const out=new Uint8Array(size),dv=new DataView(out.buffer);
    const exponent=Math.floor(Math.log2(count)),range=16*(2**exponent);
    dv.setUint32(0,font.signature);dv.setUint16(4,count);dv.setUint16(6,range);
    dv.setUint16(8,exponent);dv.setUint16(10,16*count-range);
    let offset=12+16*count,head;
    tags.forEach((key,i)=>{
        const p=12+16*i,data=font.data.get(key);
        for(let j=0;j<4;j++)out[p+j]=key.charCodeAt(j);
        out.set(data,offset);
        if(key==="head"){if(data.length<12)throw Error("Invalid font header");head=offset;dv.setUint32(head+8,0);}
        dv.setUint32(p+4,checksum(out.subarray(offset,offset+data.length)));
        dv.setUint32(p+8,offset);dv.setUint32(p+12,data.length);offset+=Math.ceil(data.length/4)*4;
    });
    if(head===undefined)throw Error("Missing font header");
    dv.setUint32(head+8,(0xb1b0afba-checksum(out))>>>0);
    return out;
}
exports.convert=async (handler,files,from,to,ctx)=>{
    const results=[];
    for(const f of files){
        const src=tables(f.bytes);
        if(src.signature===0x4f54544f){
            results.push({...f,name:f.name.replace(/\.[^.]*$/,"")+".otf",bytes:encode(src)});
            continue;
        }
        const retained=new Map();
        for(const key of layout)if(src.data.has(key)){retained.set(key,src.data.get(key));src.data.delete(key);}
        const [converted]=await handler.doConvert([{...f,bytes:encode(src)}],from,to,ctx);
        const result=tables(converted.bytes);
        const glyphs=f=>new DataView(f.buffer,f.byteOffset,f.byteLength).getUint16(4);
        if(glyphs(src.data.get("maxp"))!==glyphs(result.data.get("maxp")))throw Error("Font glyph index mismatch");
        for(const [key,bytes] of retained)result.data.set(key,bytes);
        results.push({...converted,bytes:encode(result)});
    }
    return results;
};
