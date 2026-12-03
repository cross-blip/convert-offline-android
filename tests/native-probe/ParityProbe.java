package org.offlineconvert.android;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;

/** Calls the same job executor as the Android activity, under the application's UID. */
public final class ParityProbe extends Instrumentation {
    private Context context;
    private File root;
    private Class<?> target, pipeline;
    private Constructor<?> create;
    private Object runner;
    private Method run;
    private int jobs;
    private final StringBuilder checks = new StringBuilder();

    private boolean audioRouteOnly;

    public void onCreate(Bundle args) {
        super.onCreate(args);
        audioRouteOnly = args != null && "true".equals(args.getString("audioRouteOnly"));
        start();
    }
    public void onStart() {
        Bundle report = new Bundle();
        try {
            context = getTargetContext().getApplicationContext();
            root = Files.createTempDirectory(context.getCacheDir().toPath(), "parity-").toFile();
            ClassLoader loader = context.getClassLoader();
            Class<?> converter = loader.loadClass("org.offlineconvert.android.NativeConverter");
            target = loader.loadClass("org.offlineconvert.android.NativeFormat");
            pipeline = loader.loadClass("org.offlineconvert.android.NativePipeline");
            Constructor<?> ctor = converter.getDeclaredConstructor(Context.class);
            ctor.setAccessible(true);
            runner = ctor.newInstance(context);
            create = pipeline.getDeclaredConstructor(Context.class, converter, File.class);
            create.setAccessible(true);
            run = pipeline.getDeclaredMethod("run", Uri.class, String.class, String.class, target, boolean.class);
            run.setAccessible(true);
            if (audioRouteOnly) {
                imageAudioRoute(loader);
                report.putString("stream", "\n" + checks);
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (Arrays.asList(getContext().getAssets().list("")).contains("03-turkce-veri.csv")) {
                comparison(loader);
                report.putString("stream", "\n" + checks);
                finish(Activity.RESULT_OK, report);
                return;
            }
            File text = fixture("deneme.md", "# Deneme\n\nİstanbul çizelgesi".getBytes(StandardCharsets.UTF_8));
            File docx = single(text, "deneme.md", "markdown", "PANDOC_DOCX");
            try (ZipFile zip = new ZipFile(docx)) {
                if (zip.getEntry("word/document.xml") == null) throw new AssertionError("Missing DOCX content");
            }
            File plain = single(docx, "deneme.docx", "docx", "PANDOC_PLAIN");
            if (!new String(Files.readAllBytes(plain.toPath()), StandardCharsets.UTF_8).contains("İstanbul"))
                throw new AssertionError("Pandoc Unicode round trip");
            checks.append("Markdown → DOCX → text (İstanbul)\n");
            File typ = fixture("pages.typ", "= One\n#pagebreak()\n= Two".getBytes(StandardCharsets.UTF_8));
            File pdf = single(typ, "pages.typ", "typst", "DOCUMENT_PDF");
            List<?> pages = convert(pdf, "pages.pdf", null, "PAGE_QOI");
            if (pages.size() != 2) throw new AssertionError("Expected two QOI files");
            for (Object value : pages) {
                byte[] data = Files.readAllBytes(resultFile(value).toPath());
                if (data.length < 22 || data[0] != 'q' || data[1] != 'o') throw new AssertionError("QOI signature");
            }
            checks.append("Typst → two-page PDF → two QOI files\n");
            File restored = single(resultFile(pages.get(0)), "page.qoi", null, "PNG");
            if (Files.readAllBytes(restored.toPath())[1] != 'P') throw new AssertionError("PNG signature");
            checks.append("QOI → PNG\n");
            File archive = new File(root, "nested.zip");
            try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(archive))) {
                zip.putNextEntry(new ZipEntry("nested/note.txt"));
                zip.write("payload".getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
                zip.putNextEntry(new ZipEntry("empty")); zip.closeEntry();
            }
            File seven = single(archive, "nested.zip", null, "ARCHIVE_7Z");
            List<?> entries = convert(seven, "nested.7z", null, "UNPACK");
            if (entries.size() != 2) throw new AssertionError("Expected two archive entries");
            boolean nested = false, empty = false;
            for (Object value : entries) {
                Field name = value.getClass().getDeclaredField("name"); name.setAccessible(true);
                String path = (String)name.get(value);
                if (path.equals("nested/note.txt")) nested = resultFile(value).length() == 7;
                if (path.equals("empty")) empty = resultFile(value).length() == 0;
            }
            if (!nested || !empty) throw new AssertionError("Archive contents");
            checks.append("ZIP → 7z → nested file and empty file\n");
            File mesh = fixture("triangle.obj", "v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3".getBytes(StandardCharsets.UTF_8));
            File glb = single(mesh,"triangle.obj",null,"MODEL_GLB");
            if (Files.readAllBytes(glb.toPath())[0]!='g') throw new AssertionError("GLB signature");
            File preview = single(glb,"triangle.glb",null,"PNG");
            if (android.graphics.BitmapFactory.decodeFile(preview.getPath()).getWidth()!=960) throw new AssertionError("Model preview");
            checks.append("OBJ → GLB → 960 px PNG preview\n");
            File csv = fixture("tablo.csv", "şehir,alan\nİzmir,\"iki, hücre\"\n".getBytes(StandardCharsets.UTF_8));
            File db = single(csv,"tablo.csv","csv","DATA_DB");
            File again = single(db,"tablo.db",null,"DATA_CSV");
            String content = new String(Files.readAllBytes(again.toPath()),StandardCharsets.UTF_8);
            if (!content.contains("İzmir,\"iki, hücre\"")) throw new AssertionError("Quoted CSV field");
            Class<?> graph=loader.loadClass("org.offlineconvert.android.NativeGraph");
            Method paths=graph.getDeclaredMethod("paths", String.class,String.class); paths.setAccessible(true);
            Map<?,?> routes=(Map<?,?>)paths.invoke(null,"tablo.db","application/vnd.sqlite3");
            Object docxTarget=Enum.valueOf(target.asSubclass(Enum.class),"PANDOC_DOCX");
            List<?> steps=(List<?>)routes.get(docxTarget);
            if (steps==null || steps.size()!=2) throw new AssertionError("SQLite → DOCX route");
            Method follow=pipeline.getDeclaredMethod("follow",Uri.class,String.class,String.class,List.class,boolean.class);
            follow.setAccessible(true);
            File stepDir=new File(root,"graph"); if (!stepDir.mkdir()) throw new IOException("mkdir");
            List<?> reports=(List<?>)follow.invoke(create.newInstance(context,runner,stepDir),Uri.fromFile(db),"tablo.db",null,steps,false);
            File extracted=single(resultFile(reports.get(0)),"report.docx","docx","PANDOC_PLAIN");
            if (!new String(Files.readAllBytes(extracted.toPath()),StandardCharsets.UTF_8).contains("İzmir"))
                throw new AssertionError("Missing table contents");
            checks.append("CSV → SQLite → CSV and SQLite → DOCX pipeline\n");
            File utf = single(text,"deneme.txt",null,"UTF32_BE");
            File utf8 = single(utf,"deneme.txt",null,"UTF8");
            if (!Arrays.equals(Files.readAllBytes(utf8.toPath()),Files.readAllBytes(text.toPath()))) throw new AssertionError("Unicode round trip");
            checks.append("UTF-8 → UTF-32 BE → UTF-8\n");
            File json=fixture("veri.json","{\"şehir\":\"İzmir\",\"sayı\":[2,4]}".getBytes(StandardCharsets.UTF_8));
            File yaml=single(json,"veri.json",null,"SITE_CONFIG_YAML");
            File back=single(yaml,"veri.yml",null,"SITE_CONFIG_JSON");
            String restoredJson=new String(Files.readAllBytes(back.toPath()),StandardCharsets.UTF_8);
            if(!restoredJson.contains("İzmir")||!restoredJson.contains("sayı"))throw new AssertionError("Native YAML round trip");
            checks.append("Native site engine: Unicode JSON → YAML → JSON\n");
            File pointer=single(csv,"tablo.csv",null,"SITE_TOJSON_JSON");
            if(!new String(Files.readAllBytes(pointer.toPath()),StandardCharsets.UTF_8).contains("İzmir"))
                throw new AssertionError("Original CSV to JSON module");
            File siteArchive=single(json,"veri.json",null,"SITE_SEVENZIP_7Z");
            List<?> extractedArchive=convert(siteArchive,"veri.7z",null,"SITE_SEVENZIP_ANY");
            if(extractedArchive.size()!=1||!Arrays.equals(Files.readAllBytes(json.toPath()),Files.readAllBytes(resultFile(extractedArchive.get(0)).toPath())))
                throw new AssertionError("7-Zip content");
            checks.append("Native site JSON/CSV and 7-Zip extraction\n");
            File tune=fixture("melodi.rtttl","Song:d=4,o=5,b=120:c,e,g".getBytes(StandardCharsets.UTF_8));
            File midi=single(tune,"melodi.rtttl",null,"SITE_MIDICODEC_MID");
            File wav=single(midi,"melodi.mid",null,"SITE_MIDISYNTH_WAV");
            File flo=single(wav,"melodi.wav",null,"SITE_FLO_FLO");
            File floatPcm=single(flo,"melodi.flo",null,"SITE_FLO_F32LE");
            if(floatPcm.length()<4096)throw new AssertionError("MIDI/FLO audio chain");
            checks.append("RTTTL → MIDI → WAV → FLO → float PCM\n");
            File scss=fixture("style.scss","@use \"sass:math\"; p { width: math.div(12px, 2); }".getBytes(StandardCharsets.UTF_8));
            File css=single(scss,"style.scss",null,"SITE_CSS_CSS");
            if(!new String(Files.readAllBytes(css.toPath()),StandardCharsets.UTF_8).contains("6px"))throw new AssertionError("Dart Sass");
            File program=fixture("hello.c","#include <stdio.h>\nint main(void){puts(\"Merhaba\");}".getBytes(StandardCharsets.UTF_8));
            File wasm=single(program,"hello.c",null,"SITE_CLANG_WASM_EXE");
            File stdout=single(wasm,"hello.wasm",null,"SITE_WASIRUNNER_TXT");
            if(!new String(Files.readAllBytes(stdout.toPath()),StandardCharsets.UTF_8).contains("Merhaba"))throw new AssertionError("C to WASI stdout");
            checks.append("Dart Sass standard module, C → WASI → output text\n");
            File forced=single(json,"wrong.bin","site:json","SITE_CONFIG_YAML");
            if(!new String(Files.readAllBytes(forced.toPath()),StandardCharsets.UTF_8).contains("İzmir"))
                throw new AssertionError("Explicit input override");
            checks.append("Explicit input format on a mislabeled file\n");
            Object yamlTarget=Enum.valueOf(target.asSubclass(Enum.class),"SITE_CONFIG_YAML");
            Object wrong=Enum.valueOf(target.asSubclass(Enum.class),"SITE_MIDISYNTH_WAV");
            Class<?> observer=loader.loadClass("org.offlineconvert.android.NativePipeline$Progress");
            List<String> notes=new ArrayList<>();
            Object listener=java.lang.reflect.Proxy.newProxyInstance(loader,new Class<?>[]{observer},(obj,method,values)->{
                if(values!=null && values.length>0)notes.add(String.valueOf(values[0]));return null;
            });
            Method automatic=pipeline.getDeclaredMethod("automatic",Uri.class,String.class,String.class,String.class,List.class,boolean.class,boolean.class,observer);
            automatic.setAccessible(true);
            List<?> recovered=automatic(automatic,listener,json,"veri.json","application/json",Arrays.asList(wrong,yamlTarget));
            if(notes.size()<3 || !new String(Files.readAllBytes(resultFile(recovered.get(0)).toPath()),StandardCharsets.UTF_8).contains("İzmir"))
                throw new AssertionError("Automatic reroute");
            checks.append("Automatic reroute after a failed conversion\n");
            File jsonZip=new File(root,"veri.zip");
            try(ZipOutputStream z=new ZipOutputStream(new FileOutputStream(jsonZip))){
                z.putNextEntry(new ZipEntry("data/veri.json"));z.write(Files.readAllBytes(json.toPath()));z.closeEntry();
            }
            Object unpackTarget=Enum.valueOf(target.asSubclass(Enum.class),"SITE_SEVENZIP_ANY");
            List<?> expanded=automatic(automatic,listener,jsonZip,"veri.zip","application/zip",Arrays.asList(unpackTarget,yamlTarget));
            if(!new String(Files.readAllBytes(resultFile(expanded.get(0)).toPath()),StandardCharsets.UTF_8).contains("İzmir"))
                throw new AssertionError("Open-ended archive reroute");
            checks.append("ZIP → identify extracted JSON → YAML\n");
            for(String asset:getContext().getAssets().list("")){
                if(asset.equals("four-layers.xcf")){
                    File model=new File(root,asset);
                    try(InputStream src=getContext().getAssets().open(asset)){Files.copy(src,model.toPath());}
                    List<?> layers=convert(model,asset,"site:xcf","SITE_XCF_PNG");
                    if(layers.size()!=4)throw new AssertionError("GIMP layer count");
                    int[] sizes={16,24,32,48};
                    for(int i=0;i<sizes.length;i++){
                        if(android.graphics.BitmapFactory.decodeFile(resultFile(layers.get(i)).getPath()).getWidth()!=sizes[i])
                            throw new AssertionError("GIMP layer order");
                    }
                    checks.append("GIMP project → four named PNG layers\n");
                }
                if(asset.equals("chart-slide.pptx")){
                    File slide=new File(root,asset);
                    try(InputStream src=getContext().getAssets().open(asset)){Files.copy(src,slide.toPath());}
                    File onePage=single(slide,asset,"site:pptx","SITE_PPTXRENDERER_PDF");
                    try(android.os.ParcelFileDescriptor fd=android.os.ParcelFileDescriptor.open(onePage,android.os.ParcelFileDescriptor.MODE_READ_ONLY);
                        android.graphics.pdf.PdfRenderer renderer=new android.graphics.pdf.PdfRenderer(fd);
                        android.graphics.pdf.PdfRenderer.Page page=renderer.openPage(0)){
                        if(renderer.getPageCount()!=1 || Math.abs((double)page.getWidth()/page.getHeight()-16.0/9)>.01)
                            throw new AssertionError("Slide page size or count");
                    }
                    checks.append("Reference PowerPoint → one 16:9 PDF page\n");
                }
                if(asset.equals("transport.ts")){
                    File media=new File(root,asset);
                    try(InputStream src=getContext().getAssets().open(asset)){Files.copy(src,media.toPath());}
                    List<?> capture=convert(media,asset,"site:mpegts","SITE_FFMPEG_SAP");
                    if(capture.size()!=3)throw new AssertionError("SAP/SDP/RTP capture");
                    Class<?> site=loader.loadClass("org.offlineconvert.android.NativeSite");
                    Method batch=site.getDeclaredMethod("run",Context.class,converter,File.class,List.class,List.class,String.class,target);
                    batch.setAccessible(true);
                    File dest=Files.createTempDirectory(root.toPath(),"session-").toFile();
                    Object transport=Enum.valueOf(target.asSubclass(Enum.class),"SITE_FFMPEG_MPEGTS");
                    List<?> result=(List<?>)batch.invoke(null,context,runner,dest,Arrays.asList(Uri.fromFile(resultFile(capture.get(1))),
                        Uri.fromFile(resultFile(capture.get(2)))),Arrays.asList("session.sdp","session.rtp"),"site:sdp",transport);
                    byte[] bytes=Files.readAllBytes(resultFile(result.get(0)).toPath());
                    if(bytes.length<376 || bytes[0]!=0x47 || bytes[188]!=0x47)throw new AssertionError("Recovered MPEG-TS");
                    checks.append("MPEG-TS → SAP/SDP/RTP → playable MPEG-TS\n");
                }
            }
            report.putString("stream", "\n" + checks);
            finish(Activity.RESULT_OK, report);
        } catch (Throwable e) {
            report.putString("stream", "\n" + checks + android.util.Log.getStackTraceString(e));
            finish(Activity.RESULT_CANCELED, report);
        } finally { if (root != null) remove(root); }
    }

    private void imageAudioRoute(ClassLoader loader) throws Exception {
        String name = "screenshot.jpg";
        String mime = "image/jpeg";
        Class<?> graph = loader.loadClass("org.offlineconvert.android.NativeGraph");
        Method paths = graph.getDeclaredMethod("paths", String.class, String.class);
        paths.setAccessible(true);
        Object flac = Enum.valueOf(target.asSubclass(Enum.class), "SITE_FFMPEG_FLAC");
        Object meyda = Enum.valueOf(target.asSubclass(Enum.class), "SITE_MEYDA_AUDIO");
        Map<?, ?> routes = (Map<?, ?>) paths.invoke(null, name, mime);
        List<?> route = (List<?>) routes.get(flac);
        if (!Arrays.asList(meyda, flac).equals(route)) throw new AssertionError("JPG → FLAC: " + route);
        Map<?, ?> video = (Map<?, ?>) paths.invoke(null, "recording.mp4", "video/mp4");
        if (!Collections.singletonList(flac).equals(video.get(flac)))
            throw new AssertionError("MP4 should still extract FLAC directly");

        File input = new File(root, name);
        android.graphics.Bitmap image = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888);
        image.eraseColor(android.graphics.Color.BLUE);
        try (OutputStream out = new FileOutputStream(input)) {
            if (!image.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out))
                throw new AssertionError("JPEG fixture generation failed");
        } finally { image.recycle(); }

        Class<?> progress = loader.loadClass("org.offlineconvert.android.NativePipeline$Progress");
        Method method = pipeline.getDeclaredMethod("automatic", Uri.class, String.class, String.class, String.class,
            List.class, boolean.class, boolean.class, progress);
        method.setAccessible(true);
        Object listener = Proxy.newProxyInstance(loader, new Class<?>[]{progress}, (o, m, args) -> {
            checks.append(args[0]).append('\n');
            return null;
        });
        List<?> results = automatic(method, listener, input, name, mime, route);
        byte[] bytes = Files.readAllBytes(resultFile(results.get(0)).toPath());
        if (bytes.length < 100 || !new String(bytes, 0, 4, StandardCharsets.US_ASCII).equals("fLaC"))
            throw new AssertionError("Invalid FLAC result");
        checks.append("PASS JPEG → Meyda WAV → FLAC, with direct MP4 → FLAC route preserved\n");
    }

    private void comparison(ClassLoader loader) throws Exception {
        File output = context.getExternalFilesDir("comparison");
        if (output == null) throw new IOException("No comparison output directory");
        Class<?> graph = loader.loadClass("org.offlineconvert.android.NativeGraph");
        Method paths = graph.getDeclaredMethod("paths", String.class, String.class);
        Method choices = graph.getDeclaredMethod("simpleFormats", String.class, Map.class);
        Method family = graph.getDeclaredMethod("family", target);
        paths.setAccessible(true);
        choices.setAccessible(true);
        family.setAccessible(true);
        Class<?> progress = loader.loadClass("org.offlineconvert.android.NativePipeline$Progress");
        Object listener = java.lang.reflect.Proxy.newProxyInstance(loader,new Class<?>[]{progress},(object,method,args)->null);
        Method automatically = pipeline.getDeclaredMethod("automatic",Uri.class,String.class,String.class,String.class,List.class,
            boolean.class,boolean.class,progress);
        automatically.setAccessible(true);
        String[][] fixtures = {
            {"03-turkce-veri.csv","text/csv","json","SITE_TOJSON_JSON","03-turkce-veri.json"},
            {"04-css-yerlesimi.html","text/html","svg","SITE_HTMLTOSVG_SVG","04-css-yerlesimi.svg"},
            {"05-grafikli-sunum.pptx","application/vnd.openxmlformats-officedocument.presentationml.presentation","pdf","SITE_PPTXRENDERER_PDF","05-grafikli-sunum.pdf"},
            {"06-asimetrik-model.obj","model/obj","png","SITE_THREEJS_PNG","06-asimetrik-model.png"}
        };
        for (String[] item : fixtures) {
            File input = new File(root,item[0]);
            try (InputStream stream=getContext().getAssets().open(item[0])) {
                Files.copy(stream,input.toPath());
            }
            Map<?,?> routes=(Map<?,?>)paths.invoke(null,item[0],item[1]);
            List<?> simple=(List<?>)choices.invoke(null,item[0],routes);
            Object chosen=null;
            for(Object candidate:simple)if(item[2].equals(family.invoke(null,candidate))){
                chosen=candidate;
                break;
            }
            if (chosen==null || !((Enum<?>)chosen).name().equals(item[3])) throw new AssertionError("Unexpected default for "+item[0]+": "+chosen);
            List<?> result=automatic(automatically,listener,input,item[0],item[1],(List<?>)routes.get(chosen));
            if (result.size()!=1) throw new AssertionError("Unexpected output count for "+item[0]);
            File saved=resultFile(result.get(0));
            switch (item[2]) {
                case "json":
                    org.json.JSONArray rows=new org.json.JSONArray(new String(Files.readAllBytes(saved.toPath()),StandardCharsets.UTF_8));
                    if(rows.length()!=4 || !rows.getJSONObject(0).getString("kimlik").equals("001")
                            || !rows.getJSONObject(1).getString("not").equals("İlk satır\nİkinci satır")
                            || !rows.getJSONObject(3).getString("adet").isEmpty())throw new AssertionError("CSV row content");
                    break;
                case "svg":
                    String svg=new String(Files.readAllBytes(saved.toPath()),StandardCharsets.UTF_8);
                    if(!svg.contains("viewBox=\"0 0 960 720\""))throw new AssertionError("HTML viewport");
                    break;
                case "pdf":
                    try (android.os.ParcelFileDescriptor fd=android.os.ParcelFileDescriptor.open(saved,android.os.ParcelFileDescriptor.MODE_READ_ONLY);
                         android.graphics.pdf.PdfRenderer renderer=new android.graphics.pdf.PdfRenderer(fd);
                         android.graphics.pdf.PdfRenderer.Page page=renderer.openPage(0)) {
                        if(renderer.getPageCount()!=1 || Math.abs(page.getWidth()/(double)page.getHeight()-16.0/9)>.01)
                            throw new AssertionError("Slide page count or aspect ratio");
                    }
                    break;
                case "png":
                    android.graphics.Bitmap bitmap=android.graphics.BitmapFactory.decodeFile(saved.getPath());
                    Set<Integer> tones=new HashSet<>();
                    if(bitmap!=null)for(int y=0;y<bitmap.getHeight();y+=5)
                        for(int x=0;x<bitmap.getWidth();x+=5)tones.add(bitmap.getPixel(x,y));
                    if(tones.size()<4)throw new AssertionError("Model missing lighting: "+tones.size());
                    bitmap.recycle();
                    break;
            }
            Files.copy(saved.toPath(),new File(output,item[4]).toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            checks.append("PASS ").append(item[0]).append(" -> ").append(item[4]).append(" with ").append(item[3]).append('\n');
        }
        if (context.getPackageManager().getPackageInfo(context.getPackageName(),0).versionCode>=9) {
            StringBuilder html=new StringBuilder("<html><body><div style=\"display:grid;grid-template-columns:repeat(2,minmax(0,1fr))\">"
                +"<div style=\"display:flex;gap:8px\"><span style=\"flex:1\">One</span><span style=\"flex:1\">Two</span></div>"
                +"<p>Right column</p></div>");
            for(int i=0;i<100;i++) html.append("<p>Paragraph ").append(i).append("</p>");
            html.append("<p>zzEndMark</p></body></html>");
            File longHtml=fixture("layout-long.html",html.toString().getBytes(StandardCharsets.UTF_8));
            File merged=single(longHtml,longHtml.getName(),"site:html","SITE_HTMLTOSVG_SVG");
            String svg=new String(Files.readAllBytes(merged.toPath()),StandardCharsets.UTF_8);
            if (!svg.contains("translate(0 720.0)") || !svg.contains("zzEndMark") || svg.contains("data:image/svg+xml;base64,"))
                throw new AssertionError("Multi-page SVG must retain the later pages as vectors");
            Files.copy(merged.toPath(),new File(output,"layout-long.svg").toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            checks.append("PASS multi-page HTML to SVG preserves the final paragraph\n");
        }
    }

    private List<?> automatic(Method method,Object listener,File input,String name,String mime,List<?> path)throws Exception{
        File dir=Files.createTempDirectory(root.toPath(),"auto-").toFile();
        return (List<?>)method.invoke(create.newInstance(context,runner,dir),Uri.fromFile(input),name,mime,null,path,false,false,listener);
    }
    private File fixture(String name, byte[] bytes) throws IOException {
        File file = new File(root, name);
        Files.write(file.toPath(), bytes);
        return file;
    }
    private List<?> convert(File input, String name, String reader, String key) throws Exception {
        File dir = new File(root, "job-" + ++jobs);
        if (!dir.mkdir()) throw new IOException("Cannot create test directory");
        Object format = Enum.valueOf(target.asSubclass(Enum.class), key);
        return (List<?>)run.invoke(create.newInstance(context, runner, dir), Uri.fromFile(input), name, reader, format, false);
    }
    private File resultFile(Object result) throws Exception {
        Field field = result.getClass().getDeclaredField("file"); field.setAccessible(true);
        return (File)field.get(result);
    }
    private File single(File input, String name, String reader, String key) throws Exception {
        List<?> files = convert(input, name, reader, key);
        if (files.size() != 1) throw new AssertionError(key + " result count");
        return resultFile(files.get(0));
    }
    private void remove(File path) {
        File[] children = path.listFiles();
        if (children != null) for (File child : children) remove(child);
        path.delete();
    }
}
