package org.offlineconvert.android;

import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.json.JSONObject;

final class SiteArchive {
    private SiteArchive() {}
    private static final Set<String> COMPRESSED_TAR=new HashSet<>(Arrays.asList("gzip","xz","bzip2"));
    private static List<String> tool(Context c,String... args){
        List<String> cmd=new ArrayList<>();
        cmd.add(new File(c.getApplicationInfo().nativeLibraryDir,"libconvert_sevenzip.so").getPath());
        cmd.addAll(Arrays.asList(args));
        return cmd;
    }
    private static List<NativePipeline.Result> extract(Context c,NativeConverter cv,File dir,File source)
            throws IOException,InterruptedException {
        File list=new File(dir,"entries.txt");
        cv.execute(tool(c,"l","-slt","-ba","-sccUTF-8","--",source.getPath()),source,list,true);
        if(list.length()>16L*1024*1024)throw new IOException("Archive directory too large");
        List<NativePipeline.Result> results=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        try(BufferedReader reader=Files.newBufferedReader(list.toPath(),StandardCharsets.UTF_8)){
            String path=null;
            boolean folder=false;
            for(;;){
                String line=reader.readLine();
                if(line==null || line.isEmpty()){
                    if(path!=null && !folder){
                        String safe=NativeSite.relative(path,"");
                        if(!seen.add(safe))throw new IOException("Duplicate archive path: "+safe);
                        File out=new File(dir,"entry-"+results.size());
                        cv.execute(tool(c,"x","-so","-spd","-y","-bd","-bsp0","--",source.getPath(),path),source,out,true);
                        results.add(new NativePipeline.Result(out,safe));
                    }
                    path=null;folder=false;if(line==null)break;
                }else if(line.startsWith("Path = "))path=line.substring(7);
                else if(line.equals("Folder = +") || line.startsWith("Attributes = D"))folder=true;
            }
        }
        if(results.isEmpty())throw new IOException("Archive contains no regular files");
        return results;
    }
    private static void pack(Context c,NativeConverter cv,File work,File out,String type,JSONObject options,List<String> entries)
            throws IOException,InterruptedException {
        List<String> cmd=tool(c,"a","-t"+type,"-y","-bd","-spd");
        if(options.has("compression")&&!type.equals("tar"))cmd.add("-mx="+options.optInt("compression",5));
        cmd.add("--");cmd.add(out.getPath());cmd.addAll(entries);
        cv.execute(cmd,work,out,false,work);
        if(!out.isFile())throw new IOException("Archive creation produced no output");
    }
    static List<NativePipeline.Result> convert(Context context, NativeConverter cv, File dir,
            String handler, String from, NativeFormat target, List<String> names, JSONObject options)
            throws IOException, InterruptedException {
        File input = new File(dir, "source-0");
        File output = new File(dir, "result." + target.extension);
        String to = NativeSite.codec(target);
        int level = options.optInt("compression", -1);
        if (level < -1 || level > 9) throw new IOException("Compression must be between 0 and 9");
        switch (handler) {
            case "gzip":
            case "svgz":
                ArchiveStreams.gzip(input, output, to.equals("gz") || to.equals("svgz"),
                    handler.equals("svgz"), level, cv::check);
                break;
            case "zstd":
                SiteTools.command(context, cv, dir, "zstd", output, "-q", "-" + (level < 0 ? 3 : 1 + level * 2),
                    "-f", "-o", output.getPath(), "--", input.getPath());
                break;
            case "tar":
                SiteTools.command(context, cv, dir, "archive", output, to, output.getPath(),
                    "repack", input.getPath());
                break;
            case "jszip":
                if (to.equals("ANY")) return unzip(cv, dir, names);
                if (!from.equals("ANY")) throw new IOException("Select files to pack as ZIP");
                zip(cv, dir, names, output, level);
                break;
            default:
                throw new IOException("Unknown archive module");
        }
        String name = handler.equals("jszip") && names.size() > 1 ? "archive.zip" : target.outputName(names.get(0));
        return Collections.singletonList(new NativePipeline.Result(output, name));
    }

    private static String zipPath(String path) throws IOException {
        if (path.startsWith("/") || path.startsWith("\\") || path.indexOf(':') >= 0)
            throw new IOException("Invalid ZIP path");
        return NativeSite.relative(path, "");
    }

    private static void zip(NativeConverter cv, File dir, List<String> names, File output, int level)
            throws IOException {
        if (names.size() > ArchiveStreams.MAX_ENTRIES) throw new IOException("Too many ZIP entries");
        Set<String> seen = new HashSet<>();
        ArchiveStreams.Budget budget = new ArchiveStreams.Budget();
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(output))) {
            zip.setLevel(level);
            for (int i = 0; i < names.size(); i++) {
                String path = zipPath(names.get(i));
                if (!seen.add(path)) throw new IOException("Duplicate ZIP entry: " + path);
                ArchiveStreams.writeZipEntry(zip, new File(dir, "source-" + i), path, level, budget, cv::check);
            }
        }
    }

    private static List<NativePipeline.Result> unzip(NativeConverter cv, File dir, List<String> names)
            throws IOException {
        List<NativePipeline.Result> results = new ArrayList<>();
        Set<String> seen = new HashSet<>(), stems = new HashSet<>();
        ArchiveStreams.Budget budget = new ArchiveStreams.Budget();
        int count = 0;
        for (int i = 0; i < names.size(); i++) {
            String prefix = "";
            if (names.size() > 1) {
                String name = new File(names.get(i)).getName();
                int dot = name.lastIndexOf('.');
                String stem = zipPath(dot > 0 ? name.substring(0, dot) : name);
                prefix = stem;
                for (int n = 2; !stems.add(prefix); n++) prefix = stem + " (" + n + ")";
                prefix += "/";
            }
            try (ZipFile zip = new ZipFile(new File(dir, "source-" + i))) {
                if (zip.size() > ArchiveStreams.MAX_ENTRIES - count) throw new IOException("Too many ZIP entries");
                count += zip.size();
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    cv.check();
                    ZipEntry entry = entries.nextElement();
                    String name = prefix + zipPath(entry.getName());
                    if (entry.isDirectory()) continue;
                    if (!seen.add(name)) throw new IOException("Duplicate ZIP entry: " + name);
                    File output = new File(dir, "zip-entry-" + results.size());
                    ArchiveStreams.readZipEntry(zip, entry, output, budget, cv::check);
                    results.add(new NativePipeline.Result(output, name));
                }
            }
        }
        if (results.isEmpty()) throw new IOException("Archive contains no regular files");
        return results;
    }

    static List<NativePipeline.Result> run(Context c,NativeConverter cv,File dir,List<String> names,String from,
            NativeFormat target,JSONObject options)throws IOException,InterruptedException {
        String to=NativeSite.codec(target);
        File input=new File(dir,"source-0");
        if(to.equals("ANY")){
            if(from.equals("ANY"))throw new IOException("Select an archive to extract");
            return extract(c,cv,dir,input);
        }
        if(COMPRESSED_TAR.contains(from)&&to.equals("tar")){
            List<NativePipeline.Result> files=extract(c,cv,dir,input);
            if(files.size()!=1)throw new IOException("Expected one TAR stream");
            return Collections.singletonList(new NativePipeline.Result(files.get(0).file,target.outputName(names.get(0))));
        }
        File root=new File(dir,"contents");
        Files.createDirectory(root.toPath());
        List<NativePipeline.Result> entries=new ArrayList<>();
        if(names.size()==1 && !from.equals("ANY") && !(from.equals("tar")&&COMPRESSED_TAR.contains(to)))
            entries.addAll(extract(c,cv,dir,input));
        else for(int i=0;i<names.size();i++)entries.add(new NativePipeline.Result(new File(dir,"source-"+i),names.get(i)));
        for(NativePipeline.Result item:entries){
            File local=new File(root,NativeSite.relative(item.name,""));
            Files.createDirectories(local.toPath().getParent());
            Files.move(item.file.toPath(),local.toPath());
        }
        String name=target.outputName(names.size()==1?names.get(0):"archive");
        File out=new File(dir,"result."+target.extension);
        if(COMPRESSED_TAR.contains(to)){
            String tarName;
            if(from.equals("tar") && names.size()==1)tarName=NativeSite.relative(names.get(0),"");
            else{
                tarName="archive.tar";
                File tar=new File(dir,tarName);pack(c,cv,root,tar,"tar",options,Collections.singletonList("."));
                root=dir;
            }
            pack(c,cv,root,out,to,options,Collections.singletonList("./"+tarName));
            name=tarName+"."+target.extension;
        }else pack(c,cv,root,out,to,options,Collections.singletonList("."));
        return Collections.singletonList(new NativePipeline.Result(out,name));
    }
}
