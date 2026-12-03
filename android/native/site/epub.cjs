const {unzipSync,strFromU8,strToU8}=require("fflate");
const mimeByExt={png:"image/png",jpg:"image/jpeg",jpeg:"image/jpeg",webp:"image/webp",gif:"image/gif",svg:"image/svg+xml",css:"text/css",woff:"font/woff",woff2:"font/woff2",mp3:"audio/mpeg",mp4:"video/mp4"};
function chapterBook(file,Parser){
    const entries=unzipSync(file.bytes), parser=new Parser();
    const xml=key=>{
        if(!entries[key])throw Error("Missing EPUB resource "+key);
        return parser.parseFromString(strFromU8(entries[key]),"text/xml");
    };
    function locate(base,value){
        if(!value||value[0]==="#"||/^[a-z][a-z\d+.-]*:/i.test(value)||value.startsWith("//"))return null;
        const u=new URL(value,"file:///"+base);
        try{return decodeURIComponent(u.pathname.slice(1));}catch(e){return u.pathname.slice(1);}
    }
    const root=xml("META-INF/container.xml").querySelector("rootfile");
    if(!root)throw Error("Missing EPUB rootfile");
    const opfPath=root.getAttribute("full-path"),opf=xml(opfPath);
    const manifest=new Map(),types=new Map(),chapterIds=new Map();
    for(const item of opf.querySelectorAll("manifest item")){
        const name=locate(opfPath,item.getAttribute("href"));
        if(name){manifest.set(item.getAttribute("id"),name);types.set(name,item.getAttribute("media-type"));}
    }
    const spine=Array.from(opf.querySelectorAll("spine itemref"),ref=>manifest.get(ref.getAttribute("idref"))).filter(Boolean);
    if(!spine.length)throw Error("Empty EPUB reading order");
    spine.forEach((path,i)=>chapterIds.set(path,"chapter-"+(i+1)));
    const html=parser.parseFromString('<html><head><meta charset="utf-8"></head><body></body></html>',"text/html");
    const title=html.createElement("title");
    const titleNode=Array.from(opf.querySelectorAll("*")).find(n=>String(n.localName).split(":").pop()==="title");
    title.textContent=titleNode?titleNode.textContent:file.name;html.head.appendChild(title);
    const style=html.createElement("style");
    style.textContent="body{max-width:800px;margin:2rem auto;padding:0 2rem;line-height:1.6}img{max-width:100%;height:auto}.epub-section{page-break-after:always}.epub-section:last-child{page-break-after:auto}";
    html.head.appendChild(style);
    const cache=new Map(),seenStyles=new Set(),pending=new Set();
    function embedded(base,value){
        const path=locate(base,value);
        if(!path||!entries[path]||pending.has(path))return value;
        if(!cache.has(path)){
            const type=types.get(path)||mimeByExt[path.split(".").pop().toLowerCase()]||"application/octet-stream";
            pending.add(path);
            const data=type==="text/css"?strToU8(css(path,strFromU8(entries[path]))):entries[path];
            cache.set(path,"data:"+type+";base64,"+data.toBase64());
            pending.delete(path);
        }
        return cache.get(path)+(value.includes("#")?value.slice(value.indexOf("#")):"");
    }
    function css(base,source){
        return source.replace(/@import\s+(["'])([^"']+)\1/g,(all,q,ref)=>"@import url("+q+embedded(base,ref)+q+")")
            .replace(/url\(\s*(["']?)([^)'"]+)\1\s*\)/gi,(all,q,ref)=>'url("'+embedded(base,ref.trim())+'")');
    }
    for(const chapter of spine){
        const doc=xml(chapter),chapterId=chapterIds.get(chapter);
        for(const node of doc.querySelectorAll("*")){
            const tag=String(node.localName||node.tagName).toLowerCase();
            if(node.hasAttribute("id"))node.setAttribute("id",chapterId+"-"+node.getAttribute("id"));
            if(tag==="a" && node.hasAttribute("name"))node.setAttribute("name",chapterId+"-"+node.getAttribute("name"));
            for(const attr of ["src","poster","href","xlink:href","data"]){
                if(!node.hasAttribute(attr))continue;
                const ref=node.getAttribute(attr),dest=ref.startsWith("#")?chapter:locate(chapter,ref);
                if(tag==="a" && attr==="href" && chapterIds.has(dest)){
                    const frag=ref.indexOf("#");node.setAttribute(attr,"#"+chapterIds.get(dest)+(frag<0?"":"-"+ref.slice(frag+1)));continue;
                }
                if(tag!=="link")node.setAttribute(attr,embedded(chapter,ref));
            }
            if(node.hasAttribute("style"))node.setAttribute("style",css(chapter,node.getAttribute("style")));
            if(node.hasAttribute("srcset"))node.setAttribute("srcset",node.getAttribute("srcset").split(/,\s*(?!base64,)/).map(v=>{
                const [path,...rest]=v.trim().split(/\s+/);return [embedded(chapter,path),...rest].join(" ");
            }).join(", "));
            if(tag==="style")node.textContent=css(chapter,node.textContent);
        }
        for(const node of doc.querySelectorAll("head style, head link")){
            if(String(node.localName).toLowerCase()==="style"){html.head.appendChild(node.cloneNode(true));continue;}
            const path=locate(chapter,node.getAttribute("href"));
            if(!path || !entries[path] || seenStyles.has(path))continue;
            if((node.getAttribute("rel")||"").toLowerCase()==="stylesheet"){
                seenStyles.add(path);const el=html.createElement("style");el.textContent=css(path,strFromU8(entries[path]));html.head.appendChild(el);
            }
        }
        const body=doc.querySelector("body");
        if(!body)throw Error("EPUB chapter has no body: "+chapter);
        const section=html.createElement("section");section.className="epub-section";section.id=chapterId;
        for(const el of Array.from(body.childNodes))section.appendChild(el.cloneNode(true));
        html.body.appendChild(section);
    }
    return {...file,name:file.name.replace(/\.[^.]*$/,"")+".html",bytes:strToU8("<!DOCTYPE html>\n"+html.documentElement.outerHTML)};
}
exports.convert=(files,Parser)=>files.map(f=>chapterBook(f,Parser));
