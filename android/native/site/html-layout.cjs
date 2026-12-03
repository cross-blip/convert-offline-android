/* Adapt static CSS rows to the table layout supported by the offline document renderer. */
const px = value => /^\d+(\.\d+)?px$/i.test(value || "") ? parseFloat(value) : null;

function tracksOf(value) {
    const supported=/^(?:\d+(?:\.\d+)?(?:fr|px|%)|minmax\(\s*0(?:px)?\s*,\s*\d+(?:\.\d+)?fr\s*\))$/i;
    const split=(value || "").trim().match(/[^\s(]+\([^()]*\([^()]*\)[^()]*\)|[^\s(]+\([^()]*\)|[^\s]+/g)||[];
    const expanded=[];
    for (const track of split) {
        const repeat=track.match(/^repeat\(\s*(\d+)\s*,\s*(.+)\)$/i);
        const items=repeat&&Number(repeat[1])<=16?tracksOf(repeat[2]):null;
        if (items) {
            for (let i=0;i<Number(repeat[1]);i++) expanded.push(...items);
        } else if (supported.test(track)) {
            const size=track.match(/(\d+(?:\.\d+)?)(fr|px|%)(?:\s*\))?$/i);
            expanded.push({amount:Number(size[1]),unit:size[2].toLowerCase()});
        } else return null;
        if (expanded.length>16) return null;
    }
    return expanded.length?expanded:null;
}

function columnWidths(tracks, width) {
    const fixed=track=>track.unit==="%"?width*track.amount/100:track.unit==="px"?track.amount:0;
    const free=width-tracks.reduce((total,track)=>total+fixed(track),0);
    if (free<0) return null;
    const shares=tracks.reduce((total,track)=>total+(track.unit==="fr"?track.amount:0),0);
    const widths=tracks.map(track=>track.unit==="fr"?(shares?free*track.amount/shares:0):fixed(track));
    return widths.every(size=>size>=1)?widths:null;
}

function declarations(source) {
    const values = {};
    const items=source.match(/(?:[^;("'\\]|\\[\s\S]|"[^"\\]*(?:\\.[^"\\]*)*"|'[^'\\]*(?:\\.[^'\\]*)*'|\((?:[^()]|\([^()]*\))*\))+/g)||[];
    for (const item of items) {
        const split = item.indexOf(":");
        if (split >= 0) values[item.slice(0,split).trim().toLowerCase()] = item.slice(split+1).trim();
    }
    return values;
}

function adapt(html, Parser, viewport) {
    const document = new Parser().parseFromString(html,"text/html");
    const rules = [];
    for (const style of document.querySelectorAll("style")) {
        const css = style.textContent.replace(/\/\*[\s\S]*?\*\//g,"");
        // Leave nested rules and conditional styles to MuPDF's native stylesheet parser.
        if (css.includes("@")) continue;
        for (const m of css.matchAll(/([^{}]+)\{([^{}]+)\}/g)) {
            try {
                rules.push({nodes:new Set(document.querySelectorAll(m[1].trim())),style:declarations(m[2]),
                    structural:/[:>+~]/.test(m[1])});
            } catch (_) { /* Unsupported selectors remain in the original stylesheet. */ }
        }
    }
    const styles=new Map();
    const styleOf = node => {
        if (!styles.has(node)) styles.set(node,Object.assign({},
            ...rules.filter(rule=>rule.nodes.has(node)).map(rule=>rule.style),
            declarations(node.getAttribute("style") || "")));
        return styles.get(node);
    };
    const assigned=new Map(), limits=new Map();
    const availableTo = node => {
        if (!node || node.nodeType!==1) return Math.max(1,viewport-44);
        if (!limits.has(node)) {
            const outer=assigned.get(node) ?? availableTo(node.parentNode);
            const style=styleOf(node), explicit=px(style.width);
            const padding=(style.padding||"").trim().split(/\s+/).map(px);
            const left=px(style["padding-left"]) ?? padding[3] ?? padding[1] ?? padding[0] ?? 0;
            const right=px(style["padding-right"]) ?? padding[1] ?? padding[0] ?? 0;
            const inner=explicit!==null && style["box-sizing"]==="content-box" ? explicit+left+right : explicit;
            limits.set(node,Math.max(1,Math.min(outer,inner ?? outer)-left-right));
        }
        return limits.get(node);
    };
    const layout = [];
    for (const node of document.querySelectorAll("article,aside,div,footer,header,main,nav,section")) {
        const style = styleOf(node), children = Array.from(node.children);
        if (children.length<2 || children.length>16 || Array.from(node.childNodes).some(n=>n.nodeType===3&&n.textContent.trim())) continue;
        const tracks=style.display==="grid"?tracksOf(style["grid-template-columns"]):null;
        const grid = tracks && tracks.length>=2 &&
            !style["grid-template-areas"] && !style["grid-template-rows"] && !style["grid-auto-flow"] &&
            children.every(child=>Object.keys(styleOf(child)).every(key=>!key.startsWith("grid-")));
        const flex = style.display==="flex" && (!style["flex-direction"] || style["flex-direction"]==="row") &&
            (!style["flex-wrap"] || style["flex-wrap"]==="nowrap");
        const spaceBetween = flex && style["justify-content"]==="space-between" && children.length===2 &&
            children.every(child=>Object.keys(styleOf(child)).every(key=>!key.startsWith("flex")&&key!=="order"));
        const equalFlex=flex && children.every(child=>{
            const style=styleOf(child);
            return !style.order && /^1(?:\s+1(?:\s+0(?:%|px)?)?)?$/.test(style.flex||"");
        });
        if (!grid && !spaceBetween && !equalFlex) continue;
        const template=grid?tracks:children.map(()=>({amount:1,unit:"fr"}));
        const gap=px(style["column-gap"]||(style.gap||"").trim().split(/\s+/).at(-1))||0;
        const columns=columnWidths(template,availableTo(node)-gap*(template.length+1));
        if (!columns) continue;
        children.forEach((child,index)=>assigned.set(child,columns[index%columns.length]));
        layout.push({node,children,columns,gap,spaceBetween});
    }
    if (!layout.length) return html;
    const element = (tag,style) => {
        const node=document.createElement(tag);
        node.setAttribute("style",style);
        return node;
    };
    for (const {node,children,columns,gap,spaceBetween} of layout.reverse()) {
        const table=element("table","width:100%;border-collapse:separate;border-spacing:"+gap+"px");
        const body=document.createElement("tbody");
        table.appendChild(body);
        let row;
        for(const [i,child] of children.entries()){
            const index=i%columns.length;
            if(!index){row=document.createElement("tr");body.appendChild(row);}
            const inline=declarations(child.getAttribute("style")||"");
            const retained=Object.assign({},...rules.filter(rule=>rule.structural&&rule.nodes.has(child)).map(rule=>rule.style),inline);
            if(Object.keys(retained).length)child.setAttribute("style",Object.entries(retained).map(([k,v])=>k+":"+v).join(";"));
            const cell=element("td","vertical-align:top;padding:0;width:"+Math.floor(columns[index])+"px"+
                (spaceBetween&&index===1?";text-align:right":""));
            cell.appendChild(child);row.appendChild(cell);
        }
        node.setAttribute("style",(node.getAttribute("style")||"")+";display:block!important");
        node.appendChild(table);
    }
    return "<!doctype html>\n"+document.documentElement.outerHTML;
}

exports.run = Parser => {
    try {
        const source=new Uint8Array(siteRead(0)), input=new TextDecoder().decode(source);
        const width=JSON.parse(siteMeta()).width;
        const changed=adapt(input,Parser,width);
        const bytes=changed===input?source:new TextEncoder().encode(changed);
        siteWrite(0,bytes.buffer,bytes.byteOffset,bytes.byteLength);
        siteFinish('[{"name":"layout.html"}]');
    } catch (error) {
        siteFail(String(error)+(error.stack?"\n"+error.stack:""));
    }
};
