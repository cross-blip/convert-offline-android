const esc=s=>String(s).replace(/&/g,"&amp;").replace(/</g,"&lt;").replace(/>/g,"&gt;").replace(/"/g,"&quot;");
const rgbaColor=String.raw`rgba\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*([\d.]+)\s*\)`;
const rgbaValue=new RegExp("^"+rgbaColor+"$");
const rgbaFill=new RegExp('\\sfill="'+rgbaColor+'"',"g");
const chartSvg=Symbol("chartSvg");
function svgFill(r,g,b,alpha){
    return 'fill="rgb('+[r,g,b].join(",")+')" fill-opacity="'+alpha+'"';
}
function length(value,base,fallback=0){
    if(!value||value==="auto")return fallback;
    const n=parseFloat(value);
    if(!Number.isFinite(n))return fallback;
    return value.endsWith("%")?base*n/100:value.endsWith("pt")?n*4/3:n;
}
function dimension(node,key){
    const parent=node.parentElement,base=parent?dimension(parent,key):0;
    return length(node.style && node.style[key],base,base);
}
function textRow(node,width){
    const runs=[],metric=new OffscreenCanvas(1,1).getContext("2d");
    const metricSize=16;
    metric.font=metricSize+"px ConvertSans";
    function visit(n,s){
        if(n.nodeType===3){
            for(const token of (n.textContent||"").match(/\s+|[\u3000-\u9fff]|[^\s\u3000-\u9fff]+/g)||[]){
                const advance=/^[\u3000-\u9fff]$/.test(token)?metricSize:metric.measureText(token).width;
                const w=(advance||token.length*metricSize*.56)*s.size/metricSize;
                runs.push({token,w,style:s});
            }
            return;
        }
        if(!n.style)return;
        const z=n.style;
        const next={size:length(z.fontSize,s.size,s.size),color:z.color||s.color,bold:z.fontWeight||s.bold,
            italic:z.fontStyle||s.italic};
        if(n.localName==="br"){runs.push({newline:true});return;}
        for(const child of n.childNodes)visit(child,next);
    }
    const base={size:length(node.style.fontSize,width,16),color:"#111",bold:"normal",italic:"normal"};
    visit(node,base);
    const lines=[[]],sizes=[0];let i=0;
    for(const f of runs){
        if(f.newline||sizes[i] && sizes[i]+f.w>width && f.token.trim()){i++;lines.push([]);sizes.push(0);}
        if(!f.newline){lines[i].push(f);sizes[i]+=f.w;}
    }
    const lineHeight=node.style.lineHeight;
    const h=lineHeight&&/^\d*\.?\d+$/.test(lineHeight)?Number(lineHeight)*base.size:length(lineHeight,base.size,base.size*1.15);
    const content=lines.map((line,index)=>{
        let x=node.style.textAlign==="center"?(width-sizes[index])/2:node.style.textAlign==="right"?width-sizes[index]:0;
        return line.map(f=>{
            const s=f.style,at=x;x+=f.w;
            return '<text xml:space="preserve" x="'+at+'" y="'+(index*h+s.size*.85)+'" font-family="sans-serif" font-size="'+s.size+'" font-weight="'+esc(s.bold)+'" font-style="'+esc(s.italic)+'" fill="'+esc(s.color)+'">'+esc(f.token)+'</text>';
        }).join("");
    }).join("");
    return {content,height:h*lines.length};
}
function contentOf(node,pw,ph){
    const st=node.style||{},tag=String(node.localName||"").toLowerCase();
    const w=length(st.width,pw,pw),h=length(st.height,ph,ph);
    if(tag==="svg")return {content:node.outerHTML.replace(rgbaFill,(_,r,g,b,a)=>" "+svgFill(r,g,b,a)),height:h};
    if(tag==="img")return {content:'<image width="'+w+'" height="'+h+'" xlink:href="'+esc(node.getAttribute("src")||"")+'"/>',height:h};
    if(st.visibility==="hidden"||st.display==="none")return {content:"",height:0};
    if(node[chartSvg])return {content:node[chartSvg],height:h};
    if(tag==="span"||Array.from(node.childNodes).some(e=>e.nodeType===3&&e.textContent.trim()||e.nodeType===1&&e.localName==="span"))
        return textRow(node,w);
    let content="";
    const bg=st.backgroundColor||st.background||"";
    if(bg&&bg!=="transparent"&&!bg.startsWith("url(")){
        const rgba=bg.match(rgbaValue);
        const paint=rgba?svgFill(...rgba.slice(1)):'fill="'+esc(bg)+'"';
        content+='<rect width="'+w+'" height="'+h+'" '+paint+'/>';
    }
    const children=Array.from(node.children||[]).map(n=>({n,r:contentOf(n,w,h)}));
    const flow=children.filter(({n})=>n.style && n.style.position!=="absolute" && n.localName!=="svg");
    const flowHeight=flow.reduce((v,{r})=>v+r.height,0);
    let y=length(st.paddingTop,h)+(st.justifyContent==="center"?(h-flowHeight)/2:st.justifyContent==="flex-end"?h-flowHeight:0);
    let x=length(st.paddingLeft,w);
    for(const {n,r} of children){
        const ns=n.style||{},abs=ns.position==="absolute"||n.localName==="svg";
        const nw=length(ns.width,w,w),nh=length(ns.height,h,h),nx=length(ns.left,w,abs?0:x),ny=length(ns.top,h,abs?0:y);
        let transform="translate("+nx+" "+ny+")";
        const rot=(ns.transform||"").match(/rotate\(([-\d.]+)deg\)/);
        if(rot)transform+=" rotate("+rot[1]+" "+nw/2+" "+nh/2+")";
        if((ns.transform||"").includes("scaleX(-1)"))transform+=" translate("+nw+" 0) scale(-1 1)";
        if((ns.transform||"").includes("scaleY(-1)"))transform+=" translate(0 "+nh+") scale(1 -1)";
        content+='<g transform="'+transform+'">'+r.content+'</g>';
        if(!abs){if(st.flexDirection==="row")x+=nw+length(st.gap,w);else y+=r.height+length(ns.marginBottom,h);}
    }
    return {content,height:st.height?h:flowHeight};
}
function environment(Parser, renderChart){
    globalThis.DOMParser=class extends Parser{
        parseFromString(input,type){
            const doc=super.parseFromString(input,type);
            if(type!=="text/html")for(const el of doc.querySelectorAll("*")){
                if(el.localName.includes(":"))Object.defineProperty(el,"localName",{value:el.localName.split(":").pop()});
            }
            return doc;
        }
    };
    globalThis.document=new Parser().parseFromString("<html><head></head><body></body></html>","text/html");
    const create=document.createElement.bind(document);
    document.createElement=tag=>{
        const el=create(tag);
        if(tag.toLowerCase()==="canvas")el.getContext=()=>new OffscreenCanvas(2,2).getContext("2d");
        return el;
    };
    globalThis.requestAnimationFrame=fn=>{Promise.resolve().then(()=>fn(Date.now()));return 1;};
    globalThis.cancelAnimationFrame=()=>{};
    globalThis.AbortController=class{
        constructor(){this.signal={aborted:false,addEventListener(){},removeEventListener(){}};}
        abort(){this.signal.aborted=true;}
    };
    URL.createObjectURL=blob=>"data:"+(blob.type||"application/octet-stream")+";base64,"+blob.data.toBase64();
    URL.revokeObjectURL=()=>{};
    globalThis.queueSlideChart=(element,option,size)=>{
        globalThis.slideCharts.push(()=>{
            element[chartSvg]=renderChart(option,size);
        });
    };
}
exports.pages=async (Parser,unzip,build,render,renderChart)=>{
    try{
        environment(Parser,renderChart);
        globalThis.sitePhase="reading the presentation";
        const archive=await unzip(siteRead(0)),book=build(archive),files=[];
        if(!book.slides.length)throw Error("Presentation has no slides");
        for(const slide of book.slides){
            globalThis.slideCharts=[];
            const stage=render(book,slide,{externalMedia:"block"});
            document.body.appendChild(stage.element);
            try{
                globalThis.sitePhase="drawing slide "+(files.length+1);
                for(const paint of slideCharts)paint();
                await Promise.resolve();
                const page='<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="'+book.width+'" height="'+book.height+'" viewBox="0 0 '+book.width+' '+book.height+'">'+contentOf(stage.element,book.width,book.height).content+'</svg>';
                const bytes=new TextEncoder().encode(page);
                siteWrite(files.length,bytes.buffer,bytes.byteOffset,bytes.byteLength);
                files.push({name:"slide-"+files.length+".svg",width:book.width,height:book.height});
            }finally{stage.dispose();stage.element.remove();}
        }
        siteFinish(JSON.stringify(files));
    }catch(e){siteFail(String(e)+"\n"+e.stack);}
};
