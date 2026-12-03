/* Adapt static CSS rows to the table layout supported by the offline document renderer. */
const px = value => /^\d+(\.\d+)?px$/i.test(value || "") ? parseFloat(value) : null;

function declarations(source) {
    const values = {};
    for (const item of source.split(";")) {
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
    const styleOf = node => Object.assign({},
        ...rules.filter(rule=>rule.nodes.has(node)).map(rule=>rule.style),
        declarations(node.getAttribute("style") || ""));
    const layout = [];
    for (const node of document.querySelectorAll("article,aside,div,footer,header,main,nav,section")) {
        const style = styleOf(node), children = Array.from(node.children);
        if (children.length<2 || children.length>16 || Array.from(node.childNodes).some(n=>n.nodeType===3&&n.textContent.trim())) continue;
        const widths = (style["grid-template-columns"] || "").trim().split(/\s+/);
        const grid = style.display==="grid" && widths.length>=2 && widths.every(w=>/^\d+(\.\d+)?fr$/.test(w)&&parseFloat(w)>0) &&
            !style["grid-template-areas"] && !style["grid-template-rows"] && !style["grid-auto-flow"] &&
            children.every(child=>Object.keys(styleOf(child)).every(key=>!key.startsWith("grid-")));
        const spaceBetween = style.display==="flex" && style["justify-content"]==="space-between" &&
            children.length===2 && (!style["flex-direction"] || style["flex-direction"]==="row") &&
            (!style["flex-wrap"] || style["flex-wrap"]==="nowrap") &&
            children.every(child=>Object.keys(styleOf(child)).every(key=>!key.startsWith("flex")&&key!=="order"));
        if (!grid && !spaceBetween) continue;
        let available = Math.max(1,viewport-44);
        for (let parent=node; parent && parent.nodeType===1;parent=parent.parentNode) {
            const bound=styleOf(parent), width=px(bound.width);
            if(width!==null){
                const padding=px(bound.padding)||0;
                available=Math.min(available,width-(bound["box-sizing"]==="content-box"?0:2*padding));
                break;
            }
        }
        const columns=grid?widths.map(parseFloat):[1,1];
        const gap=grid?px(style["column-gap"]||style.gap)||0:0;
        if(available<=gap*(columns.length+1))continue;
        layout.push({node,children,columns,gap,available,spaceBetween});
    }
    if (!layout.length) return html;
    const element = (tag,style) => {
        const node=document.createElement(tag);
        node.setAttribute("style",style);
        return node;
    };
    for (const {node,children,columns,gap,available,spaceBetween} of layout.reverse()) {
        const total=columns.reduce((a,b)=>a+b,0),width=available-gap*(columns.length+1);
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
            const cell=element("td","vertical-align:top;padding:0;width:"+Math.floor(width*columns[index]/total)+"px"+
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
