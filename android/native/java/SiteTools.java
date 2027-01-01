package org.offlineconvert.android;

import android.content.Context;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.json.JSONObject;

final class SiteTools {
    private SiteTools(){}
    static void command(Context c,NativeConverter cv,File dir,String tool,File output,String... args)throws IOException,InterruptedException {
        List<String> cmd=new ArrayList<>();
        cmd.add(new File(c.getApplicationInfo().nativeLibraryDir,"libconvert_"+tool+".so").getPath());
        cmd.addAll(Arrays.asList(args));
        cv.execute(cmd,new File(dir,"source-0"),output);
    }
    private static void asset(Context c,String name,File target)throws IOException {
        try(InputStream in=c.getAssets().open("site/"+name)){
            Files.copy(in,target.toPath(),StandardCopyOption.REPLACE_EXISTING);
        }
    }
    static void stub(Context c,String module,File dir)throws IOException{
        if(module.equals("turbowarp") || module.equals("vexFlow")){
            for(String item:c.getAssets().list("site")){
                boolean font=item.startsWith("font-");
                boolean score=font||item.startsWith("bravura-")||item.startsWith("academico-");
                boolean scratch=item.startsWith("scaffolding-")||item.startsWith("addons-");
                if(module.equals("vexFlow")?score:scratch)asset(c,item,new File(dir,(font?"":"asset-")+item));
            }
            return;
        }
        String name;
        switch(module) {
            case "batToExe":name="stub-D6yoFQ8Y.exe";break;
            case "htmlToExe":name="stub-DLc0yDxr.exe";break;
            case "shToElf":name="stub-BbYRGIyu.elf";break;
            default:return;
        }
        asset(c,name,new File(dir,"asset-"+name));
    }
    static void decodeFont(Context c,NativeConverter cv,File dir,int index)throws IOException,InterruptedException{
        File source=new File(dir,"source-"+index), packed=new File(dir,"font-"+index+".woff2"),sfnt=new File(dir,"font-"+index+".ttf");
        Files.move(source.toPath(),packed.toPath());
        command(c,cv,dir,"woffdec",sfnt,packed.getPath());
        Files.move(sfnt.toPath(),source.toPath());
    }
    static File encodeFont(Context c,NativeConverter cv,File dir,File source)throws IOException,InterruptedException{
        File font=new File(dir,"result.otf"),out=new File(dir,"result.woff2");
        Files.move(source.toPath(),font.toPath());
        command(c,cv,dir,"woffenc",out,font.getPath());
        return out;
    }
    static synchronized File data(Context c,NativeConverter cv,String archive)throws IOException {
        String cacheVersion = archive.equals("sdk-resources") ? "data-v5-" : "data-v4-";
        File root=new File(c.getCacheDir(),cacheVersion+archive),done=new File(root,".ready");
        if(done.isFile())return root;
        Files.createDirectories(root.toPath());
        Path base=root.getCanonicalFile().toPath();
        if (archive.startsWith("sdk-") && archive.endsWith("-w64-windows-gnu")
                && Arrays.asList(c.getAssets().list("site")).contains("sdk-windows-common.zip")) {
            extractData(c, cv, base, "sdk-windows-common");
        }
        extractData(c, cv, base, archive);
        Files.createFile(done.toPath());return root;
    }
    private static void extractData(Context c, NativeConverter cv, Path base, String archive) throws IOException {
        try(ZipInputStream zip=new ZipInputStream(new BufferedInputStream(c.getAssets().open("site/"+archive+".zip")))){
            ZipEntry entry;
            while((entry=zip.getNextEntry())!=null){
                cv.check();
                Path file=base.resolve(entry.getName()).normalize();
                if(!file.startsWith(base))throw new IOException("Invalid data path");
                if(entry.isDirectory())continue;
                Files.createDirectories(file.getParent());
                try(OutputStream out=Files.newOutputStream(file)){cv.copy(zip,out);}
            }
        }
    }
    static List<NativePipeline.Result> run(Context c,NativeConverter cv,File dir,String handler,String from,NativeFormat target,List<String> names,JSONObject options)throws IOException,InterruptedException{
        File input=new File(dir,"source-0"),out=new File(dir,"result."+target.extension);
        switch(handler){
            case "pandoc": case "typst": case "pptxRenderer": case "videoToPdf": case "svgToBlob": case "htmlToSvg":
            case "threejs": case "sqlite": case "pdfjs": case "mupdf": case "pdfparse":
                return SiteDocuments.run(c,cv,dir,handler,from,target,names,options);
            case "ImageMagick":
                SiteMedia.image(c,cv,dir,input,out,from,target,options,names.size());break;
            case "FFmpeg":
                if(SessionPackets.kind(from)||SessionPackets.kind(NativeSite.codec(target)))
                    return SiteSessions.convert(c,cv,dir,from,target,names,options);
                SiteMedia.media(c,cv,dir,input,out,from,target,options,names.size());break;
            case "mediabunny":
                SiteMedia.media(c,cv,dir,input,out,from,target,options,names.size());break;
            case "gzip": case "svgz": case "zstd": case "tar": case "jszip":
                return SiteArchive.convert(c,cv,dir,handler,from,target,names,options);
            case "jxr":
                if (input.length() > (64L << 20)) throw new IOException("JPEG XR file is too large");
                File jxr = new File(dir,"input.jxr"), bitmap = new File(dir,"decoded.bmp");
                Files.move(input.toPath(),jxr.toPath());
                command(c,cv,dir,"jxr",bitmap,"-i",jxr.getPath(),"-o",bitmap.getPath(),"-c","0");
                cv.convert(android.net.Uri.fromFile(bitmap),NativeFormat.PNG,out);
                break;
            case "bruh":
                SiteBruh.convert(input,out,from,NativeSite.codec(target),cv,options);break;
            case "sevenZip":
                return SiteArchive.run(c,cv,dir,names,from,target,options);
            case "flo":
                command(c,cv,dir,"flo",out,from,NativeSite.codec(target),input.getPath(),out.getPath());break;
            case "gopherJs":
                File go=new File(dir,"main.go");
                Files.move(input.toPath(),go.toPath());
                command(c,cv,dir,"gojs",out,go.getPath(),out.getPath());break;
            case "clang":
                SiteCompiler.compile(c,cv,dir,input,out,from,NativeSite.codec(target));break;
            case "css":
                File scss=new File(dir,"input.scss");
                Files.move(input.toPath(),scss.toPath());
                command(c,cv,dir,"dartsass",out,new File(c.getApplicationInfo().nativeLibraryDir,"libsass_snapshot.so").getPath(),
                    "--no-source-map","--no-color",scss.getPath(),out.getPath());break;
            case "wabt":
                command(c,cv,dir,from.equals("wat")?"wat2wasm":"wasm2wat",out,input.getPath(),"-o",out.getPath());break;
            case "wasiRunner":
                List<String> cmd=Arrays.asList(new File(c.getApplicationInfo().nativeLibraryDir,"libconvert_wasi.so").getPath(),
                    "run","-W","fuel=1000000000","-W","max-memory-size=268435456",input.getPath());
                cv.execute(cmd,input,out,true);break;
            case "libopenmpt":
                command(c,cv,dir,"sound",out,"tracker",input.getPath(),out.getPath(),Integer.toString(options.optInt("sampleRate",48000)));break;
            case "midiSynth":
                File font=new File(dir,"timbres.sf2");asset(c,"TimGM6mb.sf2",font);
                command(c,cv,dir,"sound",out,"midi",input.getPath(),out.getPath(),Integer.toString(options.optInt("sampleRate",44100)),font.getPath());break;
            case "espeakng":
                command(c,cv,dir,"speech",out,"--path="+data(c,cv,"espeak-data").getPath(),"-b","1","-v",options.optString("voice","en"),
                    "-s",Integer.toString(options.optInt("speed",175)),"-p",Integer.toString(options.optInt("pitch",50)),"-w",out.getPath(),"-f",input.getPath());break;
            case "comicsPacker":
                List<String> args=new ArrayList<>();
                String type=target.extension.equals("cbt")?"tar":target.extension.equals("cb7")?"7z":"zip";
                args.addAll(Arrays.asList("a","-t"+type,"-y","-bd"));
                if(!type.equals("tar"))args.add("-mx="+options.optInt("compression",5));
                args.add(out.getPath());
                if(names.size()==1 && from.equals("gif"))throw new IOException("Select multiple images for a GIF comic");
                for(int i=0;i<names.size();i++){
                    String n=String.format(Locale.ROOT,"%0"+Integer.toString(names.size()-1).length()+"d.%s",i,NativeFormat.extensionOf(names.get(i)));
                    Files.move(new File(dir,"source-"+i).toPath(),new File(dir,n).toPath());args.add(n);
                }
                command(c,cv,dir,"sevenzip",out,args.toArray(new String[0]));break;
            default:throw new IOException("Unknown conversion module");
        }
        if(!out.isFile())throw new IOException("Conversion produced no output");
        return Collections.singletonList(new NativePipeline.Result(out,target.outputName(names.get(0))));
    }
}
