const esc=s=>String(s).replace(/&/g,"&amp;").replace(/</g,"&lt;").replace(/>/g,"&gt;").replace(/"/g,"&quot;");
const rgbaColor=String.raw`rgba\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*([\d.]+)\s*\)`;
const rgbaValue=new RegExp("^"+rgbaColor+"$");
const rgbaFill=new RegExp('\\sfill="'+rgbaColor+'"',"g");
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
// ECharts can require a window-bound drawing surface for individual series.
function chartVector(option,width,height){
    const series=Array.isArray(option.series)?option.series:[option.series].filter(Boolean);
    const colors=option.color||["#5470c6","#91cc75","#fac858","#ee6666","#73c0de","#3ba272"];
    const left=width*.1,top=height*.1,w=width*.84,h=height*.78;
    const value=v=>{const x=v&&typeof v==="object"&&!Array.isArray(v)?v.value:v;return Number(Array.isArray(x)?x[x.length-1]:x)||0;};
    const numbers=series.flatMap(s=>(s.data||[]).map(value));
    const min=Math.min(0,...numbers),max=Math.max(1,...numbers),sy=v=>top+h*(max-v)/(max-min);
    let shapes="";
    for(let j=0;j<series.length;j++){
        const s=series[j],data=s.data||[],color=Array.isArray(colors)?colors[j%colors.length]:"#5470c6";
        if(s.type==="pie"){
            const total=data.reduce((sum,v)=>sum+Math.abs(value(v)),0),cx=width/2,cy=height/2,rad=Math.min(w,h)*.43;
            let a=-Math.PI/2;
            data.forEach((entry,i)=>{
                const b=a+2*Math.PI*Math.abs(value(entry))/(total||1);const fill=Array.isArray(colors)?colors[i%colors.length]:color;
                if(b-a>=2*Math.PI-1e-6)shapes+='<circle cx="'+cx+'" cy="'+cy+'" r="'+rad+'" fill="'+esc(fill)+'"/>';
                else shapes+='<path d="M '+cx+' '+cy+' L '+(cx+rad*Math.cos(a))+' '+(cy+rad*Math.sin(a))+' A '+rad+' '+rad+' 0 '+(b-a>Math.PI?1:0)+' 1 '+(cx+rad*Math.cos(b))+' '+(cy+rad*Math.sin(b))+' Z" fill="'+esc(fill)+'"/>';
                a=b;
            });continue;
        }
        if(s.type==="radar"){
            const radar=Array.isArray(option.radar)?option.radar[0]:option.radar,ind=radar&&radar.indicator||[];
            const cx=width/2,cy=height/2,r=Math.min(w,h)*.45;
            for(const row of data){
                const values=row.value||row,pts=values.map((v,i)=>{
                    const a=-Math.PI/2+2*Math.PI*i/values.length,f=r*Number(v)/(ind[i]&&ind[i].max||Math.max(1,...values));
                    const x=cx+Math.cos(a),y=cy+Math.sin(a);
                    shapes+='<path d="M '+cx+' '+cy+' l '+Math.cos(a)*r+' '+Math.sin(a)*r+'" stroke="#bac1c8"/>';
                    return (cx+(x-cx)*f)+","+(cy+(y-cy)*f);
                });
                shapes+='<polygon points="'+pts.join(" ")+'" fill="'+esc(color)+'" fill-opacity=".2" stroke="'+esc(color)+'"/>';
            }continue;
        }
        const count=data.length||1,dx=w/count;
        const pts=data.map((v,i)=>[left+dx*(i+.5),sy(value(v))]);
        if(s.type==="line")shapes+='<polyline points="'+pts.map(p=>p.join(",")).join(" ")+'" fill="none" stroke="'+esc(color)+'" stroke-width="2"/>';
        else if(s.type==="scatter")for(const [x,y] of pts)shapes+='<circle cx="'+x+'" cy="'+y+'" r="3" fill="'+esc(color)+'"/>';
        else for(let i=0;i<count && i<data.length;i++){
            const v=value(data[i]);shapes+='<rect x="'+(left+dx*i+dx*(j+.1)/(series.length||1))+'" y="'+Math.min(sy(0),sy(v))+'" width="'+(.8*dx/(series.length||1))+'" height="'+Math.abs(sy(v)-sy(0))+'" fill="'+esc(color)+'"/>';
        }
    }
    return '<svg xmlns="http://www.w3.org/2000/svg" width="'+width+'" height="'+height+'" viewBox="0 0 '+width+' '+height+'">'+shapes+'</svg>';
}
function environment(Parser){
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
    globalThis.queueSlideChart=(el,option,init,size)=>{
        globalThis.slideCharts.push(()=>{
        let graph;
        try{
            graph=init(null,null,{renderer:"svg",ssr:true,width:size.w,height:size.h});
            option.animation=false;graph.setOption(option);
            el.innerHTML=graph.renderToSVGString({useViewBox:true});
        }catch(e){el.innerHTML=chartVector(option,size.w,size.h);}
        finally{if(graph)graph.dispose();}
        });
    };
}
exports.pages=async (Parser,unzip,build,render)=>{
    try{
        environment(Parser);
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
