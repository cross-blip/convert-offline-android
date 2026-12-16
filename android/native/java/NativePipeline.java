package org.offlineconvert.android;

import android.content.Context;
import android.net.Uri;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Executes a conversion in the per-input job directory. Intermediates are private to that job. */
final class NativePipeline {
    private final NativeConverter converter;
    private final Context context;
    private final File directory;

    NativePipeline(Context context, NativeConverter converter, File directory) {
        this.context = context;
        this.converter = converter;
        this.directory = directory;
    }

    static final class Result {
        final File file;
        final String name;
        Result(File file, String name) { this.file = file; this.name = name; }
    }

    private static final class StepFailure extends IOException {
        final String edge;
        StepFailure(String from,NativeFormat to,IOException cause){
            super(cause.getMessage(),cause);
            edge=NativeGraph.edge(from,to);
        }
    }

    interface Progress { void write(String message); }

    List<Result> automatic(Uri source,String name,String mime,String reader,List<NativeFormat> first,
            boolean toc,boolean equivalent,Progress log)throws IOException,InterruptedException{
        return search(source,name,mime,reader,first,toc,equivalent,log,0);
    }

    private List<Result> search(Uri source,String name,String mime,String reader,List<NativeFormat> first,
            boolean toc,boolean equivalent,Progress log,int depth)throws IOException,InterruptedException{
        NativeFormat target=first.get(first.size()-1);
        boolean preserveDirect=first.size()==1 && (target == NativeFormat.ORIGINAL_JPEG ||
            NativeGraph.preferred(name,NativeGraph.family(target))==target);
        String id=reader!=null&&reader.startsWith("site:")?reader.substring(5):null;
        Set<String> rejected=new HashSet<>();
        List<NativeFormat> path=first;
        IOException failure=null;
        boolean unpacked=false;
        if(depth<4 && first.size()>1 && "ANY".equals(NativeGraph.family(first.get(0)))){
            unpacked=true;
            List<Result> contents=fromContents(source,name,mime,reader,target,toc,equivalent,log,depth);
            if(!contents.isEmpty())return contents;
        }
        while(path!=null){
            converter.check();
            File attempt=Files.createTempDirectory(directory.toPath(),"route-").toFile();
            log.write(name+" → "+path.toString());
            NativeSettings original=converter.settings;
            try{
                converter.settings=original.forStep(target,path.get(path.size()-1),true);
                return new NativePipeline(context,converter,attempt).follow(source,name,mime,reader,path,toc);
            }catch(StepFailure e){
                failure=e;log.write(e.getMessage());remove(attempt);
                if(preserveDirect)throw e;
                if(!rejected.add(e.edge))break;
            }finally{converter.settings=original;}
            if(!unpacked && depth<4 && !targetIsWrapper(target)){
                unpacked=true;
                List<Result> extracted=fromContents(source,name,mime,reader,target,toc,equivalent,log,depth);
                if(!extracted.isEmpty())return extracted;
            }
            Map<NativeFormat,List<NativeFormat>> routes=NativeGraph.paths(name,mime,id,rejected);
            path=routes.get(target);
            if(equivalent){
                for(Map.Entry<NativeFormat,List<NativeFormat>> route:routes.entrySet()){
                    if(NativeGraph.family(target).equals(NativeGraph.family(route.getKey()))
                            && (path==null||route.getValue().size()<path.size()))path=route.getValue();
                }
            }
        }
        throw failure==null?new IOException("No conversion path for "+name):failure;
    }

    private static boolean targetIsWrapper(NativeFormat target){
        return "ANY".equals(NativeGraph.family(target)) || "archive".equals(target.engine)
            || NativeSite.isSite(target)&&NativeSite.wildcardWriter(target);
    }

    private List<Result> fromContents(Uri uri,String name,String mime,String reader,NativeFormat target,boolean toc,
            boolean equivalent,Progress log,int depth)throws IOException,InterruptedException{
        String id=reader!=null&&reader.startsWith("site:")?reader.substring(5):null;
        List<NativeFormat> direct=NativeFormat.available(name,mime,id);
        for(NativeFormat unpack:direct){
            if(!"ANY".equals(NativeGraph.family(unpack)))continue;
            File box=Files.createTempDirectory(directory.toPath(),"extract-").toFile();
            boolean used=false;
            try{
                List<Result> files=new NativePipeline(context,converter,box).run(uri,name,reader,unpack,false);
                List<Result> outputs=new ArrayList<>();
                for(Result child:files){
                    converter.check();
                    String childMime=OutputFile.mime(child.name);
                    if(NativeFormat.extensionOf(child.name).equalsIgnoreCase(target.extension)){
                        outputs.add(child);continue;
                    }
                    Map<NativeFormat,List<NativeFormat>> choices=NativeGraph.paths(child.name,childMime);
                    List<NativeFormat> route=choices.get(target);
                    if(route==null&&equivalent)for(Map.Entry<NativeFormat,List<NativeFormat>> entry:choices.entrySet()){
                        if(NativeGraph.family(entry.getKey()).equals(NativeGraph.family(target))){route=entry.getValue();break;}
                    }
                    if(route==null)continue;
                    File part=Files.createTempDirectory(box.toPath(),"content-").toFile();
                    try{
                        outputs.addAll(new NativePipeline(context,converter,part).search(Uri.fromFile(child.file),child.name,childMime,
                            NativeRoutes.reader(NativeFormat.extensionOf(child.name)),route,toc,equivalent,log,depth+1));
                    }catch(IOException e){log.write(child.name+" · "+e.getMessage());remove(part);}
                }
                if(!outputs.isEmpty()){used=true;return outputs;}
            }catch(IOException e){log.write(name+" · "+e.getMessage());}
            finally{if(!used)remove(box);}
        }
        return Collections.emptyList();
    }
    private static void remove(File path){
        File[] children=path.listFiles();
        if(children!=null)for(File child:children)remove(child);
        path.delete();
    }

    List<Result> follow(Uri source, String name, String mime, String reader, List<NativeFormat> path, boolean toc)
            throws IOException, InterruptedException {
        boolean silent = NativeGraph.imageInput(name, mime);
        for (NativeFormat format : path) {
            if (!NativeGraph.supportsStreams(silent, format))
                throw new IOException("This step requires audio. To generate sound from an image, choose the Meyda WAV conversion first.");
            silent = NativeGraph.silentOutput(silent, format);
        }
        List<Result> current = Collections.emptyList();
        for (int step = 0; step < path.size(); step++) {
            NativeFormat format = path.get(step);
            List<Result> next = new ArrayList<>();
            int count = step == 0 ? 1 : current.size();
            for (int i = 0; i < count; i++) {
                converter.check();
                Result prior = step == 0 ? null : current.get(i);
                String inputName = prior == null ? name : prior.name;
                File dir = Files.createTempDirectory(directory.toPath(), "step-").toFile();
                NativePipeline stage = new NativePipeline(context, converter, dir);
                NativeFormat previous=step==0?null:path.get(step-1);
                String nextReader=prior==null?reader:NativeRoutes.reader(NativeFormat.extensionOf(inputName));
                if(NativeSite.isSite(format)&&NativeSite.isSite(previous)&&!"ANY".equals(NativeSite.id(previous)))
                    nextReader="site:"+NativeSite.id(previous);
                NativeSettings saved=converter.settings;
                try{
                    converter.settings=saved.forStep(path.get(path.size()-1),format,step==path.size()-1);
                    next.addAll(stage.run(prior==null?source:Uri.fromFile(prior.file),inputName,nextReader,format,toc&&step==path.size()-1));
                }catch(IOException error){
                    throw new StepFailure(previous==null?"":previous.name(),format,error);
                }finally{converter.settings=saved;}
                if (prior != null) prior.file.delete();
            }
            current = next;
        }
        return current;
    }

    List<Result> run(Uri uri, String name, String reader, NativeFormat format, boolean toc)
            throws IOException, InterruptedException {
        String ext = NativeFormat.extensionOf(name);
        File out = new File(directory, "output." + format.extension);
        String nameOut = format.outputName(name);
        String coder = NativeRoutes.imageCoder(ext);
        if (format == NativeFormat.ORIGINAL_JPEG) {
            if (!ext.equals("jxl")) throw new IOException("Select a JPEG XL (.jxl) file.");
            File original = stage(uri, "jxl");
            File worker = new File(context.getApplicationInfo().nativeLibraryDir, "libconvert_jxl_original.so");
            boolean restored = false;
            try {
                converter.execute(Arrays.asList(worker.getPath(), original.getPath(), out.getPath()), original, out);
                restored = out.isFile() && out.length() > 0;
            } catch (IOException failure) {
                throw new IOException("Could not restore the original JPEG. The JPEG XL file needs intact JPEG reconstruction data.", failure);
            } finally {
                if (!restored) Files.deleteIfExists(out.toPath());
            }
            if (!restored) throw new IOException("No original JPEG was restored.");
            return Collections.singletonList(new Result(out, nameOut));
        }
        if (format == NativeFormat.JPEG && ext.equals("jxl")) {
            File original = stage(uri, "jxl"), ppm = new File(directory, "decoded.ppm");
            tool("jxl_original", original, ppm, "--pixels", original.getPath(), ppm.getPath());
            magick(ppm, "PPM", out, "JPEG");
            if (!out.isFile()) throw new IOException("No JPEG conversion output");
            return Collections.singletonList(new Result(out, nameOut));
        }
        String engine = format.engine;
        if (NativeSite.isSite(format))
            return NativeSite.run(context,converter,directory,Collections.singletonList(uri),Collections.singletonList(name),reader,format);
        if (format.document || "page-image".equals(engine)) {
            File source = null;
            String sourceName = name;
            if ("typ".equals(ext)) {
                source = typeset(stage(uri, "typ"));
                if (format == NativeFormat.DOCUMENT_PDF) return Collections.singletonList(new Result(source, nameOut));
                sourceName = "intermediate.pdf";
            } else if (reader != null && !NativeFormat.directFormats(name, "").contains(NativeFormat.DOCUMENT_PDF)) {
                source = new File(directory, "intermediate.html");
                pandoc(stage(uri, ext), reader, "html5", source, false);
                sourceName = source.getName();
            } else if (format == NativeFormat.DOCUMENT_PDF && (coder != null || reader == null &&
                    NativeFormat.directFormats(name, "").contains(NativeFormat.PNG))) {
                source = new File(directory, "intermediate.png");
                toPng(uri, coder, ext, source);
                sourceName = source.getName();
            }
            NativeFormat stageFormat = "page-image".equals(engine) ? NativeFormat.DOCUMENT_PNG : format;
            List<File> pages = converter.convertDocument(source == null ? uri : Uri.fromFile(source),
                sourceName, stageFormat, directory);
            List<Result> result = new ArrayList<>();
            for (int i = 0; i < pages.size(); i++) {
                File page = pages.get(i);
                if ("page-image".equals(engine)) {
                    File output = new File(directory, "converted-" + i + "." + format.extension);
                    if (format == NativeFormat.PAGE_WEBP) converter.convert(Uri.fromFile(page), NativeFormat.WEBP, output);
                    else magick(page, "PNG", output, format.muxer);
                    page.delete();
                    page = output;
                }
                String base = nameOut.substring(0, nameOut.lastIndexOf('.'));
                result.add(new Result(page, format.pages ? base + "_" + (i + 1) + "." + format.extension : nameOut));
            }
            return result;
        }
        if ("data".equals(engine) || "text".equals(engine)) {
            NativeData data = new NativeData(converter);
            File input = stage(uri, ext);
            if (format == NativeFormat.DATA_CSV) return data.exportTables(input, directory);
            if (format == NativeFormat.DATA_DB) data.importCsv(input, out, name);
            else if (format == NativeFormat.DATA_LANG || format == NativeFormat.DATA_JSON)
                data.language(input, out, format == NativeFormat.DATA_JSON);
            else if (format == NativeFormat.DATA_HTML) data.embed(input, out, NativeData.embedMime(ext));
            else data.encode(input, out, format.muxer);
        } else if ("model".equals(engine) || NativeRoutes.modelInput(ext) && format.image()) {
            File source = stage(uri, ext);
            if (format.image()) {
                File ppm = new File(directory, "model.ppm");
                int width = converter.settings.width, height = converter.settings.height;
                if (width == 0) width = height == 0 ? 960 : Math.max(1, Math.round(height*16f/9));
                if (height == 0) height = Math.max(1, Math.round(width*9f/16));
                tool("model", source, ppm, source.getPath(), ppm.getPath(), "preview", String.valueOf(width), String.valueOf(height));
                if (format == NativeFormat.WEBP) {
                    File png = new File(directory, "model.png");
                    magick(ppm, "PPM", png, "PNG");
                    converter.convert(Uri.fromFile(png), format, out);
                } else magick(ppm, "PPM", out, format == NativeFormat.JPEG ? "JPEG" : "PNG");
            } else tool("model", source, out, source.getPath(), out.getPath(), format.muxer);
        } else if ("pandoc".equals(engine)) {
            File input;
            if (reader == null) {
                input = converter.convertDocument(uri, name, NativeFormat.DOCUMENT_XHTML, directory).get(0);
                reader = "html";
            } else input = stage(uri, ext);
            pandoc(input, reader, format.muxer, out, toc);
        } else if ("archive".equals(engine) || "unpack".equals(engine)) {
            File source = stage(uri, ext);
            if (NativeRoutes.archiveInput(name)) {
                tool("archive", source, out, format.muxer, out.getPath(), "repack", source.getPath());
            } else {
                tool("archive", source, out, format.muxer, out.getPath(), "pack", source.getPath(), OutputFile.clean(name));
            }
            if ("unpack".equals(engine)) return unpack(out);
        } else if ("magick".equals(engine)) {
            File source;
            if (coder == null) {
                source = new File(directory, "intermediate.png");
                converter.convert(uri, NativeFormat.PNG, source);
                coder = "PNG";
            } else source = stage(uri, ext);
            magick(source, coder, out, format.muxer);
        } else if (format.image() && coder != null) {
            File source = stage(uri, ext);
            if (format == NativeFormat.WEBP) {
                File png = new File(directory, "intermediate.png");
                magick(source, coder, png, "PNG");
                converter.convert(Uri.fromFile(png), format, out);
            } else magick(source, coder, out, format == NativeFormat.JPEG ? "JPEG" : "PNG");
        } else {
            converter.convert(uri, name, format, out);
        }
        if (!out.isFile()) throw new IOException("No conversion output");
        return Collections.singletonList(new Result(out, nameOut));
    }

    private File stage(Uri uri, String extension) throws IOException {
        File file = new File(directory, "original." + (extension.matches("[a-z0-9]{1,12}") ? extension : "bin"));
        if (extension.equals("jxl")) {
            try (InputStream in = context.getContentResolver().openInputStream(uri);
                 OutputStream stream = new FileOutputStream(file)) {
                if (in == null) throw new IOException("Cannot open the input file");
                byte[] buffer = new byte[65536];
                long size = 0;
                for (int n; (n = in.read(buffer)) != -1;) {
                    converter.check();
                    size += n;
                    if (size > 256L * 1024 * 1024) throw new IOException("JPEG XL input exceeds 256 MiB.");
                    stream.write(buffer, 0, n);
                }
            }
            return file;
        }
        try (InputStream in = context.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(file)) {
            converter.copy(in, out);
        }
        return file;
    }

    private void toPng(Uri uri, String coder, String ext, File out) throws IOException, InterruptedException {
        if (coder == null) converter.convert(uri, NativeFormat.PNG, out);
        else magick(stage(uri, ext), coder, out, "PNG");
    }

    private void magick(File source, String from, File out, String to) throws IOException, InterruptedException {
        List<String> args = new ArrayList<>(Arrays.asList("-limit", "thread", "2", "-limit", "memory", "128MiB",
            "-limit", "map", "256MiB", "-limit", "disk", "512MiB"));
        boolean sequence = Arrays.asList("GIF","GIF87","ICO","PSD","PSB").contains(to);
        args.add(from + ":" + source.getPath() + (sequence ? "" : "[0]"));
        if (converter.settings.width > 0 || converter.settings.height > 0)
            args.addAll(Arrays.asList("-resize", converter.settings.geometry()));
        if (to.equals("ICO")) args.addAll(Arrays.asList("-resize", "256x256>"));
        if (to.equals("JPEG")) args.addAll(Arrays.asList("-background", "white", "-alpha", "remove", "-alpha", "off", "-quality", Integer.toString(converter.settings.quality > 0 ? converter.settings.quality : 90)));
        args.add(to + ":" + out.getPath());
        tool("magick", source, out, args.toArray(new String[0]));
    }

    private void pandoc(File source, String from, String to, File out, boolean toc) throws IOException, InterruptedException {
        List<String> args = new ArrayList<>(Arrays.asList("--sandbox", "--standalone", "--from", from, "--to", to));
        if (toc) args.add("--toc");
        args.addAll(Arrays.asList("--output", out.getPath(), source.getPath()));
        tool("pandoc", source, out, args.toArray(new String[0]));
    }

    private File typeset(File input) throws IOException, InterruptedException {
        File out = new File(directory, "typeset.pdf");
        tool("typst", input, out, "compile", "--root", directory.getPath(), "--font-path", "/system/fonts",
            input.getPath(), out.getPath());
        return out;
    }

    private void tool(String tool, File source, File out, String... args) throws IOException, InterruptedException {
        File binary = new File(context.getApplicationInfo().nativeLibraryDir, "libconvert_" + tool + ".so");
        List<String> command = new ArrayList<>();
        command.add(binary.getPath());
        command.addAll(Arrays.asList(args));
        converter.execute(command, source, out);
    }

    private List<Result> unpack(File archive) throws IOException {
        List<Result> files = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(new FileInputStream(archive)))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                converter.check();
                if (entry.isDirectory()) continue;
                List<String> parts = new ArrayList<>();
                for (String part : entry.getName().split("/")) {
                    if (part.equals(".") || part.isEmpty()) continue;
                    if (part.equals("..")) throw new IOException("Unsafe archive entry");
                    parts.add(OutputFile.clean(part));
                }
                if (parts.isEmpty()) throw new IOException("Missing archive entry name");
                File output = Files.createTempFile(directory.toPath(), "entry-", ".bin").toFile();
                try (OutputStream to = new FileOutputStream(output)) { converter.copy(zip, to); }
                files.add(new Result(output, String.join("/", parts)));
            }
        }
        if (files.isEmpty()) throw new IOException("Archive contains no files");
        return files;
    }
}
