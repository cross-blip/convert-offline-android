/* Link the deployed converter's worker modules into independent native compilation units. */
const fs = require("fs");
const path = require("path");
const crypto = require("crypto");
const [assetRoot, output, packages] = process.argv.slice(2).map(x => path.resolve(x));
const esbuild = require(path.join(packages, "esbuild"));
const groups = require("./modules.json");
const chunks = fs.readdirSync(assetRoot);
const converter = chunks.find(file => /^Converter-.*\.js$/.test(file));
const loader = fs.readFileSync(path.join(assetRoot, converter), "utf8");
const imports = Array.from(loader.matchAll(/import\([`"]\.\/([\w.-]+\.js)[`"]\)/g), match => match[1]);
const aliases = {fromJson:"json", toJson:"json", midiCodec:"midi", midiSynth:"midi",
    cbzRename:"comics", cbtRename:"comics", cbrRename:"comics", cb7Rename:"comics",
    opusMagnumMain:"opusMagnum", opusMagnumTTM:"opusMagnum", opusMagnumITM:"opusMagnum"};
const plugin = {
    name:"native-ports",
    setup(build) {
        build.onLoad({filter:/opentype\.js[\\/]src[\\/]tables[\\/]gpos\.js$/}, args=>{
            const original=fs.readFileSync(args.path,"utf8");
            const lookup="var value = subtables[i](leftGlyph, rightGlyph);";
            if(original.split(lookup).length!==2)throw Error("Unexpected OpenType kerning lookup");
            // The pinned OpenType parser returns undefined for unsupported pair
            // positioning subtables in Android's Roboto. Keep supported lookups.
            return {contents:original.replace(lookup,"if (!subtables[i]) continue; "+lookup),resolveDir:path.dirname(args.path)};
        });
        build.onLoad({filter:/sshKey-[\w-]+\.js$/}, args=>{
            const original=fs.readFileSync(args.path,"utf8");
            const helper=JSON.stringify(path.join(__dirname,"ssh-hmac.cjs"));
            return {contents:"const crypto=require("+helper+");\n"+original,resolveDir:assetRoot};
        });
        build.onLoad({filter:/meyda-[\w-]+\.js$/},args=>{
            const original=fs.readFileSync(args.path,"utf8");
            // Review the image-to-audio branch, independent of unrelated chunk changes.
            const start=original.indexOf("h=2048,g=h/2;");
            const stop=original.indexOf("let C=i(S.toBuffer())",start);
            const current=start>=0&&stop>start&&crypto.createHash("sha256")
                .update(original.slice(start,stop)).digest("hex")
                ==="b26943ea7e60694133b477275cf524bba44c10c691082da8a8256db8557dfb2c";
            const marker=current?"_=new Float32Array(p*g+h),v=new Float32Array(u*h)"
                                :"h=new Float32Array(d*_+g),v=new Float32Array(u*g)";
            const begin=original.indexOf(marker);
            const end=original.indexOf("let S=l();S.fromScratch(1,r,",begin);
            if(begin<0||end<=begin)throw Error("Unexpected pinned spectrogram implementation");
            const synthesize=current?"_=new Float32Array(siteSpectrumAudio(m.buffer,p,u,r));"
                                    :"h=new Float32Array(siteSpectrumAudio(m.buffer,d,u,r));";
            return {contents:original.slice(0,begin)+synthesize+original.slice(end),resolveDir:assetRoot};
        });
        build.onResolve({filter:/^\.\/three\.module-[\w-]+\.js$/},args=>{
            if(/^(bsor|sppd|threejs)-/.test(path.basename(args.importer)))return {path:args.path,namespace:"native-three"};
        });
        build.onLoad({filter:/.*/,namespace:"native-three"},()=>({contents:"export const t=require("+JSON.stringify(path.join(__dirname,"three-renderer.cjs"))+").Renderer;",resolveDir:__dirname}));
        build.onLoad({filter:/pptxRenderer-[\w-]+\.js$/}, args=>{
            const original=fs.readFileSync(args.path,"utf8");
            // PPTX adapters are tied to their exact deployed chunk. The newer
            // bundler renamed these minified symbols without changing the chart hook.
            const hash=crypto.createHash("sha256").update(original).digest("hex");
            const symbols={
                "4600ac938c74b957857719bc3855a914472603b7a7332e4cb0cf231438e56b3a":
                    {chart:"eW", waitForImages:"t$", build:"AA", unzip:"gO", render:"NG"},
                "0aae5aca3eba3fefed9d8de3c053d8cb2d8b83276ac968a6b4c0c10c7f0d035b":
                    {chart:"HC", waitForImages:"AV", build:"jl", unzip:"Zi", render:"GE"},
                "fb095aad987a07b097ed12199b44f0af80707cdfb852d80d309df0796f25be8c":
                    {chart:"HC", waitForImages:"AV", build:"jl", unzip:"Zi", render:"GE"},
                "aa95811224b79b4131d3e0f60652580c3359ba526430da6cbb889c6c01e5e803":
                    {chart:"HC", waitForImages:"AV", build:"jl", unzip:"Zi", render:"GE"},
                "197af3efc1f3eb69f8e6c7d911f0ff3ad3b7b139881b5812871167d09a24a7b3":
                    {chartEnd:"function RG(e,t={}){", waitForImages:"Gs", build:"PN", unzip:"pj", render:"Dq"},
                "6c743b7853aaf99cd1f6e395253952a231652e00e3408e8751b3809005a53d89":
                    {chartEnd:"function RG(e,t={}){", waitForImages:"Ks", build:"PN", unzip:"pj", render:"Dq"},
                "3b43b10c4ae05d97df2613a4b8f0b9e8003f868f6b9c5f2acc8a6604cef788bf":
                    {chartEnd:"function RG(e,t={}){", waitForImages:"Ks", build:"PN", unzip:"pj", render:"Dq"},
                "c10e4cd7198726728ef9441e08969a4589bdda029edb0f30e22835965811c4ea":
                    {chartEnd:"function RG(e,t={}){", waitForImages:"Ks", build:"PN", unzip:"pj", render:"Dq"},
            }[hash];
            if(!symbols)throw Error("Unexpected pinned PPTX renderer: "+hash);
            const chartStart=original.indexOf("let f=t.chartInstances,p=new Promise(");
            const chartEnd=original.indexOf(symbols.chartEnd??("function "+symbols.chart+"(e,t,n,r){"),chartStart);
            const stop=original.indexOf("async function "+symbols.waitForImages+"(",chartEnd);
            if(chartStart<0||chartEnd<=chartStart||stop<=chartEnd)throw Error("Unexpected pinned PPTX renderer");
            const exports="export{"+symbols.build+" as build,"+symbols.unzip+" as unzip,"+symbols.render+" as render};";
            return {contents:original.slice(0,chartStart)+"globalThis.queueSlideChart(a,s,e.size);return r}"+original.slice(chartEnd,stop)+exports,resolveDir:assetRoot};
        });
        build.onResolve({filter:/^fs$|^path$|^stream$|^buffer$|^util$|^os$|^http$|^https$|^url$|^zlib$|^crypto$/}, args => {
            if (args.path === "fs") return {path:path.join(__dirname,"font-files.cjs")};
            return {path:args.path,namespace:"absent-node-service"};
        });
        build.onLoad({filter:/.*/,namespace:"absent-node-service"}, () => ({contents:"module.exports = {};"}));
        build.onResolve({filter:/^\.\/sass\.default-[\w-]+\.js$/}, args => ({path:args.path,namespace:"absent-node-service"}));
        // Upstream MIDI synthesis and 7-Zip have dedicated native backends.
        // These imports belong to other exports in the same worker chunk.
        build.onResolve({filter:/\.\/lib-[\w-]+\.js$|\.\/sevenZip-[\w-]+\.js$/}, args => {
            if (/midi-|comics-/.test(path.basename(args.importer)))
                return {path:args.path,namespace:"absent-node-service"};
        });
    }
};
fs.mkdirSync(output,{recursive:true});
async function emit(name, contents) {
    const result = await esbuild.build({stdin:{contents,resolveDir:assetRoot,sourcefile:name+".js"},
        outfile:path.join(output,name+".js"),bundle:true,format:"iife",platform:"browser",target:"es2016",
        supported:{"dynamic-import":false,"regexp-lookbehind-assertions":true,"regexp-unicode-property-escapes":true},
        nodePaths:[packages],define:{"import.meta.url":'"file:///assets/unit.js"',"process.env.NODE_ENV":'"production"'},plugins:[plugin],
        logLevel:"silent",minifySyntax:true,metafile:true});
    const sources=Object.keys(result.metafile.inputs).filter(f=>fs.existsSync(f) && path.resolve(f).startsWith(assetRoot+path.sep)).sort();
    const digests=Object.fromEntries(sources.map(f=>[path.basename(f),crypto.createHash("sha256").update(fs.readFileSync(f)).digest("hex")]));
    fs.writeFileSync(path.join(output,name+".sources.json"),JSON.stringify(digests));
}
(async()=>{
    await emit("platform", `require(${JSON.stringify(path.join(__dirname,"platform.cjs"))});`);
    for(const [group, names] of Object.entries(groups)){
        if(group==="html"){
            const epub=imports.find(file=>file.startsWith("epub-"));
            const dom=fs.readFileSync(path.join(assetRoot,epub),"utf8").match(/from["'](\.\/dom-[\w-]+\.js)["']/)[1];
            await emit(group,"import {t as Parser} from "+JSON.stringify(dom)+";require("+
                JSON.stringify(path.join(__dirname,"html-layout.cjs"))+").run(Parser);");
            continue;
        }
        if(group==="slideCharts"){
            await emit(group,"import {render} from "+JSON.stringify(path.join(__dirname,"slide-charts.mjs"))+
                ";globalThis.siteRenderSlideChart=render;");
            continue;
        }
        if(group==="slides"){
            const ppt=imports.find(file=>file.startsWith("pptxRenderer-"));
            const epub=imports.find(file=>file.startsWith("epub-"));
            const dom=fs.readFileSync(path.join(assetRoot,epub),"utf8").match(/from["'](\.\/dom-[\w-]+\.js)["']/)[1];
            await emit(group,"import {t as Parser} from "+JSON.stringify(dom)+";import {unzip,build,render} from "+JSON.stringify("./"+ppt)+";globalThis.siteSlidePages(Parser,unzip,build,render,globalThis.siteRenderSlideChart);");
            continue;
        }
        const named=[];
        // GoldSrc was introduced after the previously supported snapshots.
        const rows=names.filter(name=>!["goldsrcBmp","xspf","sshKey","lrc"].includes(name)||imports.some(file=>file.startsWith(name+"-"))).map(name=>{
            const base=aliases[name]||name;
            const file=imports.find(f=>f.startsWith(base+"-"));
            if(!file) throw Error("Missing worker for "+name);
            const exported=aliases[name]?name+"Handler":"default";
            const hasNamed=/export\s*\{[^}]*,[^}]*\}\s*;?\s*$/.test(fs.readFileSync(path.join(assetRoot,file),"utf8"));
            if(aliases[name]||hasNamed){
                named.push("import {"+exported+" as H_"+name+"} from "+JSON.stringify("./"+file)+";");
                return JSON.stringify(name)+":()=>H_"+name;
            }
            return JSON.stringify(name)+":()=>require("+JSON.stringify("./"+file)+")["+JSON.stringify(exported)+"]";
        });
        if(group==="geometry"){
            const epub=imports.find(file=>file.startsWith("epub-"));
            const parser=fs.readFileSync(path.join(assetRoot,epub),"utf8").match(/from["'](\.\/dom-[\w-]+\.js)["']/)[1];
            named.push("import {t as SceneParser} from "+JSON.stringify(parser)+";globalThis.DOMParser=SceneParser;");
        }
        if(group==="files"){
            const deployed=imports.find(file=>file.startsWith("epub-"));
            const parserChunk=fs.readFileSync(path.join(assetRoot,deployed),"utf8").match(/from["'](\.\/dom-[\w-]+\.js)["']/)[1];
            named.push("import {t as BookParser} from "+JSON.stringify(parserChunk)+";","globalThis.nativeBook=files=>require("+JSON.stringify(path.join(__dirname,"epub.cjs"))+").convert(files,BookParser);");
        }
        if(group==="font")named.push("globalThis.nativeFont=require("+JSON.stringify(path.join(__dirname,"font-sfnt.cjs"))+").convert;");
        await emit(group,named.join("\n")+"\nsiteStart({"+rows.join(",")+"});");
    }
})().catch(e=>{console.error(e);process.exitCode=1;});
