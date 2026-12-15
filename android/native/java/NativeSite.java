package org.offlineconvert.android;

import android.content.Context;
import android.net.Uri;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

final class NativeSite {
    static final class Rule {
        final String group;
        final List<String[]> inputs = new ArrayList<>();
        final List<NativeFormat> outputs = new ArrayList<>();
        final Map<String,String> byId=new HashMap<>();
        Rule(String group,String records){
            this.group=group;
            if(!records.isEmpty())for(String row:records.split("\n")){
                String[] fields=row.split("\t",-1);
                if(fields.length!=4)throw new IllegalArgumentException("Invalid format record");
                inputs.add(fields);if(!byId.containsKey(fields[2]))byId.put(fields[2],fields[1]);
            }
        }
    }
    private static final Map<String,Rule> rules=new LinkedHashMap<>();
    private static final Map<NativeFormat,String> ids=new HashMap<>();
    private static final Map<NativeFormat,JSONObject> schemas=new HashMap<>();
    static {NativeSiteIndex.load();}
    static void module(String name,String group,String records){rules.put(name,new Rule(group,records));}
    static void target(NativeFormat target,String id,String options){
        rules.get(handler(target)).outputs.add(target);ids.put(target,id);
        try{schemas.put(target,new JSONObject(options));}catch(JSONException e){throw new IllegalArgumentException(e);}
    }
    static String handler(NativeFormat f){return f.muxer.substring(0,f.muxer.indexOf('/'));}
    static String codec(NativeFormat f){return f.muxer.substring(f.muxer.indexOf('/')+1);}
    static String id(NativeFormat f){return ids.get(f);}
    static JSONObject schema(NativeFormat f){return schemas.get(f);}
    static boolean isSite(NativeFormat f){return f!=null && "site".equals(f.engine);}
    static final class Input {
        final String id, extension, mime;
        Input(String[] record){id=record[2];extension=record[0];mime=record[3];}
        public String toString(){return id+"  ·  ."+extension+"  ·  "+mime;}
        String fileName(String name){
            int dot=name.lastIndexOf('.');
            return (dot>0?name.substring(0,dot):name)+"."+extension;
        }
    }
    static Map<String,Input> inputFormats(){
        Map<String,Input> all=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for(Rule rule:rules.values())for(String[] row:rule.inputs){
            if(!"ANY".equals(row[2])&&!all.containsKey(row[2]))all.put(row[2],new Input(row));
        }
        return all;
    }
    private static String extension(String name){
        return canonical(NativeFormat.extensionOf(name));
    }
    private static String canonical(String e){
        if(e.equals("jpeg"))return "jpg";
        if(e.equals("yaml"))return "yml";
        if(e.equals("midi"))return "mid";
        if(e.equals("rtpdump")||e.equals("rtpplay"))return "rtp";
        return e;
    }
    static List<NativeFormat> together(List<String> names,List<String> mimes){
        List<NativeFormat> shared=new ArrayList<>();
        if(names.isEmpty())return shared;
        boolean allImages = true;
        for (int i = 0; i < names.size(); i++) allImages &= NativeGraph.imageInput(names.get(i), mimes.get(i));
        for(NativeFormat target:choices(names.get(0),mimes.get(0),null)){
            if (!NativeGraph.supportsStreams(allImages, target)) continue;
            Rule r=rules.get(handler(target));
            String first=choose(r,names.get(0),mimes.get(0),null);
            boolean match=true;
            for(int i=1;i<names.size();i++){
                String next=choose(r,names.get(i),mimes.get(i),null);
                if(!Objects.equals(first,next) && !(handler(target).equals("FFmpeg")&&SessionPackets.kind(first)&&SessionPackets.kind(next))){match=false;break;}
            }
            if(match)shared.add(target);
        }
        return shared;
    }
    static boolean combined(NativeFormat t){
        String h=handler(t);
        return h.equals("imageToIcs")||h.equals("comicsPacker")||h.equals("ImageMagick") && Arrays.asList("GIF","MNG","TIFF","TIF","MIFF","PDF","PS","PS2","PS3","ICO","PSD","APNG","WEBP").contains(codec(t))||h.equals("FFmpeg")&&!codec(t).equals("sap")||
                (h.equals("sevenZip")||h.equals("jszip")) && !id(t).equals("ANY");
    }
    static boolean packable(NativeFormat format,List<String> names){
        if(!isSite(format)||id(format).equals("ANY"))return false;
        String h=handler(format);
        if (zipInputArchive(h)) return !codec(format).equals("zip");
        if(h.equals("sevenZip")||h.equals("jszip"))return true;
        if(!h.equals("comicsPacker"))return false;
        String first=null;
        for(String name:names){
            String kind=choose(rules.get(h),name,"",null);
            if(kind==null || first!=null && !first.equals(kind))return false;
            first=kind;
        }
        return !("gif".equals(first)&&names.size()==1);
    }
    private static boolean zipInputArchive(String module) {
        return module.equals("brarchive") || module.equals("lzh") || module.equals("wad");
    }
    private static String choose(Rule rule,String name,String mime,String id){
        if(id!=null)return rule.byId.containsKey(id)?rule.byId.get(id):rule.byId.get("ANY");
        String ext=extension(name), generic=null, byMime=null;
        for(String[] f:rule.inputs){
            if(f[2].equals("ANY"))generic=f[1];
            else if(canonical(f[0]).equals(ext))return f[1];
            else if(!mime.isEmpty() && !mime.equals("application/octet-stream") && !mime.equals("text/plain") && f[3].equals(mime))byMime=f[1];
        }
        return byMime!=null?byMime:generic;
    }
    static boolean wildcardWriter(NativeFormat target) {
        return rules.get(handler(target)).byId.containsKey("ANY");
    }
    static boolean matches(NativeFormat target,String id) {
        if(!isSite(target)||id==null||id.equals("ANY"))return false;
        return rules.get(handler(target)).byId.containsKey(id);
    }
    static List<NativeFormat> choices(String name,String mime,String id){
        List<NativeFormat> exact=new ArrayList<>(),wild=new ArrayList<>();
        for(Rule rule:rules.values()){
            String input=choose(rule,name,mime,id);
            if(input==null)continue;
            for(NativeFormat out:rule.outputs) {
                if(codec(out).equals("ANY") && input.equals("ANY"))continue;
                if(input.equals(codec(out)) && (id==null||id.equals(id(out))) && !handler(out).equals("config"))continue;
                if(input.equals("ANY"))wild.add(out);else exact.add(out);
            }
        }
        exact.addAll(wild);return exact;
    }
    static String relative(String name,String path) throws IOException {
        if(name.isEmpty())throw new IOException("Missing output filename");
        List<String> parts=new ArrayList<>();
        for(String p:(path+"/"+name).replace('\\','/').split("/")){
            if(p.isEmpty()||p.equals("."))continue;
            if(p.equals(".."))throw new IOException("Invalid output path");
            parts.add(OutputFile.clean(p));
        }
        if(parts.isEmpty())throw new IOException("Empty output path");
        return String.join("/",parts);
    }
    static List<NativePipeline.Result> run(Context context,NativeConverter converter,File dir,List<Uri> uris,List<String> names,
            String reader,NativeFormat target) throws IOException,InterruptedException {
        String module=handler(target);
        Rule rule=rules.get(module);
        String mime=context.getContentResolver().getType(uris.get(0));
        String from=choose(rule,names.get(0),mime==null?"":mime,reader!=null&&reader.startsWith("site:")?reader.substring(5):null);
        if(module.equals("clang") && from!=null && from.endsWith(":asm") && (reader==null || !reader.startsWith("site:")))
            from=codec(target).split(":")[0]+":asm";
        if("pack:originals".equals(reader) && !module.equals("comicsPacker"))from="ANY";
        else if (module.equals("jszip") && codec(target).equals("zip") &&
                names.stream().anyMatch(NativeRoutes::archiveInput))
            throw new IOException("Use the archive originals option to pack another archive");
        if(from==null)throw new IOException("Unsupported input for "+module);
        if(uris.size()>1 && rule.group.equals("tools") && !combined(target) && !module.equals("jszip") && !(module.equals("FFmpeg")&&codec(target).equals("sap")) && !(module.equals("typst") && from.equals("svg") && codec(target).equals("pdf"))){
            List<NativePipeline.Result> results=new ArrayList<>();
            for(int i=0;i<uris.size();i++){
                converter.check();
                File part=Files.createTempDirectory(dir.toPath(),"item-").toFile();
                results.addAll(run(context,converter,part,Collections.singletonList(uris.get(i)),Collections.singletonList(names.get(i)),reader,target));
            }
            return results;
        }
        JSONArray files=new JSONArray();
        try {
            for(int i=0;i<uris.size();i++){
                File source=new File(dir,"source-"+i);
                try(InputStream in=context.getContentResolver().openInputStream(uris.get(i)); OutputStream out=new FileOutputStream(source)){converter.copy(in,out);}
                files.put(new JSONObject().put("name",names.get(i)));
            }
            JSONObject options=converter.settings.siteOptions(target);
            if ("pack:originals".equals(reader) && zipInputArchive(module)) {
                File archive = new File(dir,"archive.zip");
                SiteArchive.zip(converter,dir,names,archive,-1);
                return run(context,converter,Files.createTempDirectory(dir.toPath(),"pack-").toFile(),
                    Collections.singletonList(Uri.fromFile(archive)),Collections.singletonList("archive.zip"),
                    "site:zip",target);
            }
            if(module.equals("xcf")){
                try{return SiteMedia.layers(context,converter,dir,names);}
                catch(IOException e){converter.check();}
            }
            if(rule.group.equals("tools") || module.equals("css") && from.equals("scss"))
                return SiteTools.run(context,converter,dir,module,from,target,names,options);
            String to=codec(target);
            String effectiveFrom=from,effectiveTo=to;
            if(module.equals("font")){
                if(to.equals("woff2") && (from.equals("ttf") || from.equals("otf"))){
                    List<NativePipeline.Result> packed=new ArrayList<>();
                    for(int i=0;i<names.size();i++){
                        File part=Files.createTempDirectory(dir.toPath(),"font-").toFile();
                        packed.add(new NativePipeline.Result(SiteTools.encodeFont(context,converter,part,new File(dir,"source-"+i)),target.outputName(names.get(i))));
                    }
                    return packed;
                }
                if(from.equals("woff2")){
                    for(int i=0;i<names.size();i++)SiteTools.decodeFont(context,converter,dir,i);
                    effectiveFrom="ttf";
                }
                if(to.equals("woff2"))effectiveTo="otf";
            }
            SiteTools.stub(context,module,dir);
            JSONObject job=new JSONObject().put("handler",module).put("from",effectiveFrom).put("to",effectiveTo).put("files",files).put("options",options);
            if(effectiveTo.equals(to))job.put("toId",id(target));
            if(effectiveFrom.equals(from)){
                if(reader!=null && reader.startsWith("site:"))job.put("fromId",from.equals("ANY")?"ANY":reader.substring(5));
                else for(String[] candidate:rule.inputs){
                    if(candidate[1].equals(from) && canonical(candidate[0]).equals(extension(names.get(0)))){
                        job.put("fromId",candidate[2]);break;
                    }
                }
            }
            Files.write(new File(dir,"job.json").toPath(),job.toString().getBytes(StandardCharsets.UTF_8));
            File list=new File(dir,"results.json");
            try{SiteTools.command(context,converter,dir,"site",list,rule.group,dir.getAbsolutePath());}
            catch(IOException failure){
                if(module.equals("threejs") && names.size()==1)
                    return SiteDocuments.run(context,converter,dir,module,from,target,names,options);
                throw failure;
            }
            if(!list.isFile()||list.length()>(8L<<20))throw new IOException("Incomplete conversion");
            JSONArray result=new JSONArray(new String(Files.readAllBytes(list.toPath()),StandardCharsets.UTF_8));
            List<NativePipeline.Result> outputs=new ArrayList<>();
            for(int i=0;i<result.length();i++){
                JSONObject info=result.getJSONObject(i);File data=new File(dir,"out-"+i);
                if(!data.isFile())throw new IOException("Incomplete output");
                String outName=relative(info.getString("name"),info.optString("path",""));
                if(module.equals("font")&&to.equals("woff2")){
                    data=SiteTools.encodeFont(context,converter,Files.createTempDirectory(dir.toPath(),"font-").toFile(),data);outName=target.outputName(outName);
                }
                outputs.add(new NativePipeline.Result(data,outName));
            }
            return outputs;
        } catch(JSONException e){throw new IOException("Invalid converter metadata",e);}
    }
}
