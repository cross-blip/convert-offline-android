package org.offlineconvert.android;

import android.content.Context;
import android.net.Uri;
import android.util.Xml;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.*;
import org.json.*;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import android.graphics.*;
import android.graphics.pdf.PdfDocument;

final class SiteDocuments {
    private static final Pattern SVG_REFERENCE=Pattern.compile("url\\(\\s*(['\"]?)#([^'\")\\s]+)\\1\\s*\\)");

    private SiteDocuments(){}
    private static List<NativePipeline.Result> one(File out,String name)throws IOException{
        if(!out.isFile())throw new IOException("Document engine produced no file");
        return Collections.singletonList(new NativePipeline.Result(out,name));
    }
    private static File[] pages(File dir,String prefix)throws IOException{
        File[] files=dir.listFiles((d,n)->n.startsWith(prefix));
        if(files==null || files.length==0)throw new IOException("Document has no rendered pages");
        Arrays.sort(files,Comparator.comparing(File::getName));
        return files;
    }
    private static void combineSvg(File[] files,File out)throws IOException{
        if(files.length==1){Files.move(files[0].toPath(),out.toPath());return;}
        List<double[]> bounds=new ArrayList<>();double width=0,height=0;
        Pattern box=Pattern.compile("viewBox=\"([-+.\\dEe]+)\\s+([-+.\\dEe]+)\\s+([-+.\\dEe]+)\\s+([-+.\\dEe]+)\"");
        for(File f:files){
            String head;
            try(Reader in=Files.newBufferedReader(f.toPath(),StandardCharsets.UTF_8)){
                char[] buffer=new char[8192];int read=in.read(buffer);head=new String(buffer,0,Math.max(0,read));
            }
            Matcher dims=box.matcher(head);
            if(!dims.find())throw new IOException("Missing SVG page bounds");
            double w=Double.parseDouble(dims.group(3)),h=Double.parseDouble(dims.group(4));
            if(!(w>0 && h>0))throw new IOException("Invalid SVG page bounds");
            bounds.add(new double[]{w,h,height});width=Math.max(width,w);height+=h;
        }
        try(BufferedWriter writer=Files.newBufferedWriter(out.toPath(),StandardCharsets.UTF_8)){
            writer.write("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\" width=\""+width+"\" height=\""+height+"\" viewBox=\"0 0 "+width+" "+height+"\">");
            for(int i=0;i<files.length;i++){
                double[] b=bounds.get(i);
                appendSvgPage(writer, files[i], b, "page-"+i+"-");
            }
            writer.write("</svg>");
        }
    }
    private static String svgReference(String value, String prefix) {
        Matcher reference=SVG_REFERENCE.matcher(value);
        StringBuffer rewritten=new StringBuffer();
        while(reference.find()) reference.appendReplacement(rewritten,Matcher.quoteReplacement("url(#"+prefix+reference.group(2)+")"));
        return reference.appendTail(rewritten).toString();
    }
    private static String xml(String text) {
        return text.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");
    }
    private static void appendSvgPage(Writer out, File file, double[] bounds, String prefix) throws IOException {
        try (Reader in=Files.newBufferedReader(file.toPath(),StandardCharsets.UTF_8)) {
            out.write("<g transform=\"translate(0 "+bounds[2]+")\">");
            XmlPullParser reader=Xml.newPullParser();
            reader.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,false);
            reader.setInput(in);
            boolean inStyle=false;
            for (int event=reader.next();event!=XmlPullParser.END_DOCUMENT;event=reader.next()) {
                if (event==XmlPullParser.START_TAG) {
                    boolean root=reader.getDepth()==1;
                    if (reader.getName().equals("style")) inStyle=true;
                    out.write("<"+reader.getName());
                    for (int i=0;i<reader.getAttributeCount();i++) {
                        String attr=reader.getAttributeName(i);
                        if (root && Arrays.asList("x","y","width","height").contains(attr)) continue;
                        String value=reader.getAttributeValue(i);
                        if (attr.equals("id")) value=prefix+value;
                        else if ((attr.equals("href")||attr.equals("xlink:href")) && value.startsWith("#")) value="#"+prefix+value.substring(1);
                        else if (value.contains("url(")) value=svgReference(value,prefix);
                        out.write(" "+attr+"=\""+xml(value)+"\"");
                    }
                    if (root) out.write(" width=\""+bounds[0]+"\" height=\""+bounds[1]+"\"");
                    out.write(">");
                } else if (event==XmlPullParser.END_TAG) {
                    out.write("</"+reader.getName()+">");
                    if (reader.getName().equals("style")) inStyle=false;
                }
                else if (event==XmlPullParser.TEXT) {
                    String text=reader.getText();
                    out.write(xml(inStyle&&text.contains("url(")?svgReference(text,prefix):text));
                }
            }
            out.write("</g>");
        } catch (XmlPullParserException e) {
            throw new IOException("Invalid SVG page",e);
        }
    }
    private static List<NativePipeline.Result> slides(Context c,NativeConverter cv,File dir,File out,String name,String format,JSONObject opts)throws IOException,InterruptedException{
        File manifest=new File(dir,"results.json");
        SiteTools.command(c,cv,dir,"site",manifest,"slides",dir.getPath());
        double scale=opts.optDouble("scale",2);
        PdfDocument pdf=format.equals("pdf")?new PdfDocument():null;
        List<NativePipeline.Result> images=new ArrayList<>();
        try{
            JSONArray pages=new JSONArray(new String(Files.readAllBytes(manifest.toPath()),StandardCharsets.UTF_8));
            if(pages.length()==0)throw new IOException("Presentation has no slides");
            for(int i=0;i<pages.length();i++){
                cv.check();
                JSONObject info=pages.getJSONObject(i);
                double w=info.getDouble("width"),h=info.getDouble("height");
                File svg=new File(dir,"slide-"+i+".svg"),png=new File(dir,"slide-"+i+".png");
                Files.move(new File(dir,"out-"+i).toPath(),svg.toPath());
                int width=Math.max(1,(int)Math.round(w*scale)),height=Math.max(1,(int)Math.round(h*scale));
                SiteTools.command(c,cv,dir,"mupdf",png,"draw","-q","-F","png","-w",Integer.toString(width),"-h",Integer.toString(height),"-o",png.getPath(),svg.getPath());
                if(pdf==null){
                    String stem=name.substring(0,name.length()-4);
                    images.add(new NativePipeline.Result(png,stem+"_"+i+".png"));
                    Files.delete(svg.toPath());
                    continue;
                }
                Bitmap bitmap=BitmapFactory.decodeFile(png.getPath());
                if(bitmap==null)throw new IOException("Slide image could not be decoded");
                int pw=Math.max(1,(int)Math.round(w*.75)),ph=Math.max(1,(int)Math.round(h*.75));
                PdfDocument.Page page=pdf.startPage(new PdfDocument.PageInfo.Builder(pw,ph,i+1).create());
                try{
                    page.getCanvas().drawColor(Color.WHITE);
                    page.getCanvas().drawBitmap(bitmap,null,new Rect(0,0,pw,ph),new Paint(Paint.FILTER_BITMAP_FLAG));
                }finally{pdf.finishPage(page);bitmap.recycle();}
                Files.delete(png.toPath());Files.delete(svg.toPath());
            }
            if(pdf==null)return images;
            try(OutputStream stream=new FileOutputStream(out)){pdf.writeTo(stream);}
            return one(out,name);
        }catch(JSONException ex){throw new IOException("Invalid slide metadata",ex);}
        finally{if(pdf!=null)pdf.close();}
    }
    static List<NativePipeline.Result> run(Context c,NativeConverter cv,File dir,String h,String from,NativeFormat target,
            List<String> names,JSONObject opts)throws IOException,InterruptedException{
        String name=names.get(0),to=NativeSite.codec(target),outName=target.outputName(name);
        File raw=new File(dir,"source-0"),out=new File(dir,"result."+target.extension);
        if (h.equals("videoToPdf")) {
            if ((!from.equals("mp4") && !from.equals("webm")) || !to.equals("pdf"))
                throw new IOException("Invalid video PDF conversion");
            File poster = new File(dir, "video-poster.jpg");
            SiteTools.command(c,cv,dir,"ffmpeg",poster,"-nostdin","-protocol_whitelist","file",
                    "-i",raw.getPath(),"-map","0:v:0","-frames:v","1","-an",
                    "-vf","scale=600:600:force_original_aspect_ratio=decrease,setsar=1",
                    "-c:v","mjpeg","-pix_fmt","yuvj420p","-f","image2",poster.getPath());
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(poster.getPath(), bounds);
            VideoPdf.write(out,raw,poster,name,from,bounds.outWidth,bounds.outHeight,cv::check);
            return one(out,outName);
        }
        if(h.equals("pptxRenderer"))return slides(c,cv,dir,out,outName,to,opts);
        if(h.equals("sqlite")){
            NativeData db=new NativeData(cv);
            if(to.equals("csv"))return db.exportTables(raw,dir);
            db.importCsv(raw,out,name);return one(out,outName);
        }
        if(h.equals("threejs")){
            NativeFormat f;
            switch(to){
                case "glb":f=NativeFormat.MODEL_GLB;break;case "obj":f=NativeFormat.MODEL_OBJ;break;
                case "ply":f=NativeFormat.MODEL_PLY;break;case "stl":f=NativeFormat.MODEL_STL;break;
                case "jpeg":f=NativeFormat.JPEG;break;case "webp":f=NativeFormat.WEBP;break;
                default:f=NativeFormat.PNG;
            }
            File child=Files.createTempDirectory(dir.toPath(),"model-").toFile();
            NativeSettings previous=cv.settings;
            try{
                cv.settings=new NativeSettings(opts.optInt("width"),opts.optInt("height"),previous.quality,previous.fps,previous.sampleRate);
                return new NativePipeline(c,cv,child).run(Uri.fromFile(raw),name,null,f,false);
            }finally{cv.settings=previous;}
        }
        String ext=NativeFormat.extensionOf(name);
        if(!ext.matches("[a-zA-Z0-9]{1,20}"))ext=from.matches("[a-zA-Z0-9]{1,20}")?from:"bin";
        File input=new File(dir,"input."+ext);
        if(h.equals("htmlToSvg")){
            int width=opts.optInt("width",960);
            try {
                Files.write(new File(dir,"job.json").toPath(),
                    new JSONObject().put("width",width).toString().getBytes(StandardCharsets.UTF_8));
            } catch(JSONException error) { throw new IOException("Invalid HTML viewport",error); }
            SiteTools.command(c,cv,dir,"site",new File(dir,"out-0"),"html",dir.getPath());
            Files.move(new File(dir,"out-0").toPath(),input.toPath());
        }else Files.move(raw.toPath(),input.toPath());
        if(h.equals("pandoc")){
            List<String> args=new ArrayList<>(Arrays.asList("--sandbox","--from",from,"--to",to.equals("mathml")?"html":to));
            if(to.equals("mathml"))args.add("--mathml");else if(to.startsWith("html"))args.add("--mathjax");
            if(opts.optBoolean("toc"))args.addAll(Arrays.asList("--toc","--standalone"));
            if(to.equals("typst"))args.add("--standalone");
            if(to.equals("html")||to.equals("html5")||to.equals("revealjs"))args.add("--embed-resources");
            args.addAll(Arrays.asList("--output",out.getPath(),input.getPath()));
            SiteTools.command(c,cv,dir,"pandoc",out,args.toArray(new String[0]));return one(out,outName);
        }
        if(h.equals("typst")){
            if(from.equals("svg") && to.equals("svg"))return one(input,outName);
            File typ=input;
            if(from.equals("svg")){
                // Auto-sized pages preserve the native dimensions of each vector image.
                typ=new File(dir,"pages.typ");StringBuilder document=new StringBuilder("#set page(width:auto,height:auto,margin:0pt)\n");
                for(int i=0;i<names.size();i++){
                    File svg=i==0?input:new File(dir,"source-"+i+".svg");if(i>0)Files.move(new File(dir,"source-"+i).toPath(),svg.toPath());
                    if(i>0)document.append("#pagebreak()\n");
                    document.append("#image(\"").append(svg.getName()).append("\")\n");
                }
                Files.write(typ.toPath(),document.toString().getBytes(StandardCharsets.UTF_8));
            }
            File dest=to.equals("svg")?new File(dir,"page-{0p}.svg"):out;
            SiteTools.command(c,cv,dir,"typst",dest,"compile","--root",dir.getPath(),"--font-path","/system/fonts",typ.getPath(),dest.getPath());
            if(to.equals("svg"))combineSvg(pages(dir,"page-"),out);
            return one(out,outName);
        }
        if(h.equals("pdfparse"))to="text";
        boolean raster=Arrays.asList("png","jpeg","pnm","pgm","ppm","pam","pbm","pkm","webp").contains(to);
        boolean multi=h.equals("pdfjs") || h.equals("mupdf")&&(raster||to.equals("svg"));
        boolean stack=h.equals("htmlToSvg");
        String fmt=to.equals("webp")?"png":to;
        File dest=multi||stack?new File(dir,"page-%08d."+fmt):to.equals("webp")?new File(dir,"raster.png"):out;
        List<String> args=new ArrayList<>(Arrays.asList("convert","-F",fmt,"-o",dest.getPath()));
        List<String> options=new ArrayList<>();
        if(to.equals("svg"))options.add("text=text");
        if(raster){for(String key:Arrays.asList("width","height"))if(opts.optInt(key)>0)options.add(key+"="+opts.optInt(key));}
        if(stack)args.addAll(Arrays.asList("-W",Integer.toString(opts.optInt("width",960)), "-H",Integer.toString(opts.optInt("height",720))));
        if(!options.isEmpty())args.addAll(Arrays.asList("-O",String.join(",",options)));
        args.add(input.getPath());
        SiteTools.command(c,cv,dir,"mupdf",dest,args.toArray(new String[0]));
        if(stack){combineSvg(pages(dir,"page-"),out);return one(out,outName);}
        if(multi){
            List<NativePipeline.Result> rendered=new ArrayList<>();int i=0;
            String base=outName.substring(0,outName.length()-target.extension.length()-1);
            for(File page:pages(dir,"page-"))rendered.add(new NativePipeline.Result(page,base+"_"+(i++)+"."+target.extension));
            return rendered;
        }
        if(to.equals("webp"))cv.convert(Uri.fromFile(dest),NativeFormat.WEBP,out);
        return one(out,outName);
    }
}
