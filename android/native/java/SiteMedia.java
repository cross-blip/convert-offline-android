package org.offlineconvert.android;

import android.content.Context;
import java.io.*;
import java.util.*;
import org.json.JSONObject;

final class SiteMedia {
    private SiteMedia() {}

    static boolean encodesStreams(NativeFormat format) {
        if (!NativeSite.isSite(format)) {
            return format.engine == null ? format.muxer != null && !format.document
                : format.engine.startsWith("stream-");
        }
        String handler = NativeSite.handler(format);
        return "FFmpeg".equals(handler) || "mediabunny".equals(handler);
    }

    static boolean requiresAudio(NativeFormat format) {
        if (!encodesStreams(format)) return false;
        if (!NativeSite.isSite(format)) {
            return format.mime.startsWith("audio/") || "stream-audio".equals(format.engine);
        }
        JSONObject schema = NativeSite.schema(format);
        return format.mime.startsWith("audio/") ||
            (schema.has("sampleRate") && !schema.has("width")) ||
            NativeMedia.audioOnly(NativeSite.codec(format));
    }

    static List<NativePipeline.Result> layers(Context c,NativeConverter cv,File dir,List<String> names)throws IOException,InterruptedException{
        List<NativePipeline.Result> outputs=new ArrayList<>();
        for(int i=0;i<names.size();i++){
            File layerDir=java.nio.file.Files.createTempDirectory(dir.toPath(),"layers-").toFile();
            File labels=new File(layerDir,"names.txt");
            SiteTools.command(c,cv,dir,"imagefull",labels,"XCF:"+new File(dir,"source-"+i),"-write",
                "PNG:"+new File(layerDir,"layer-%08d.png"),"-format","%s\t%[label]\n","info:"+labels);
            String[] lines=new String(java.nio.file.Files.readAllBytes(labels.toPath()),java.nio.charset.StandardCharsets.UTF_8).split("\n");
            Map<Integer,String> titles=new HashMap<>();
            for(String line:lines){
                String[] fields=line.split("\t",2);
                if(fields.length==2&&fields[0].matches("[0-9]{1,8}"))titles.put(Integer.parseInt(fields[0]),fields[1]);
            }
            File[] files=layerDir.listFiles((parent,file)->file.matches("layer-[0-9]{8}\\.png"));
            if(files==null||files.length==0)throw new IOException("No XCF layers");
            // ImageMagick lists the background first. The project's layer list starts at the top.
            Arrays.sort(files,Collections.reverseOrder());
            String name=OutputFile.clean(names.get(i));
            int dot=name.lastIndexOf('.');
            String base=dot>0?name.substring(0,dot):name;
            for(File file:files){
                int number=Integer.parseInt(file.getName().substring(6,14));
                String label=titles.get(number);
                outputs.add(new NativePipeline.Result(file,OutputFile.clean(base+"_"+(label==null||label.isEmpty()?number:label))+".png"));
            }
        }
        return outputs;
    }
    static void image(Context c, NativeConverter cv, File dir, File input, File output,
            String reader, NativeFormat target, JSONObject options, int count)throws IOException,InterruptedException {
        List<String> cmd=new ArrayList<>(Arrays.asList("-limit","thread","2"));
        if(reader.equals("RGB")){
            int size=(int)Math.sqrt(input.length()/3);
            if(size<1)throw new IOException("Empty RGB bitmap");
            cmd.addAll(Arrays.asList("-size",size+"x"+size,"-depth","8"));
        }
        String coder=NativeSite.codec(target);
        boolean jxlToJpeg = reader.equals("JXL") && (coder.equals("JPEG") || coder.equals("JPG") || coder.equals("PJPEG"));
        for (int i = 0; i < count; i++) {
            File source = new File(dir, "source-" + i);
            if (jxlToJpeg) {
                File ppm = new File(dir, "decoded-" + i + ".ppm");
                SiteTools.command(c, cv, dir, "jxl_original", ppm, "--pixels", source.getPath(), ppm.getPath());
                cmd.add("PPM:" + ppm.getPath());
            } else {
                cmd.add(reader + ":" + source.getPath());
            }
        }
        int w=options.optInt("width",0),h=options.optInt("height",0);
        if(w>0||h>0)cmd.addAll(Arrays.asList("-resize",(w>0?Integer.toString(w):"")+"x"+(h>0?Integer.toString(h):"")+(w>0&&h>0?"!":"")));
        if(options.has("quality"))cmd.addAll(Arrays.asList("-quality",options.optString("quality")));
        if(coder.equals("ICO") && w==0 && h==0)cmd.addAll(Arrays.asList("-resize","256x256>"));
        cmd.add((jxlToJpeg ? "JPEG" : coder) + ":" + output);
        SiteTools.command(c, cv, dir, jxlToJpeg ? "magick" : "imagefull", output, cmd.toArray(new String[0]));
        if(!output.isFile()){
            String name=output.getName(),base=name.substring(0,name.lastIndexOf('.'));
            File first=new File(dir,base+"-0."+target.extension);
            if(first.isFile())java.nio.file.Files.move(first.toPath(),output.toPath());
        }
    }
    private static String encoder(String name){
        switch(name){
            case "av1":return "libaom-av1";case "vp8":return "libvpx";
            case "webp":return "libwebp";case "theora":return "libtheora";case "speex":return "libspeex";
            case "amr_nb":return "libopencore_amrnb";case "amr_wb":return "libvo_amrwbenc";
            case "adpcm_g726":return "g726";case "adpcm_g726le":return "g726le";case "adpcm_g722":return "g722";
            case "msmpeg4v3":return "msmpeg4";case "flv1":return "flv";case "ra_144":return "real_144";case "dirac":return "vc2";
            case "hevc": return "libx265";
            case "h264": return "libx264";
            case "vp9": return "libvpx-vp9";
            case "opus": return "libopus";
            case "mp3":return "libmp3lame";
            default:return name;
        }
    }
    static void media(Context c,NativeConverter cv,File dir,File input,File out,
            String reader,NativeFormat target,JSONObject options,int count)throws IOException,InterruptedException{
        transcode(c,cv,dir,input,out,reader,target,options,count,NativeSite.codec(target),null);
    }
    static void transcode(Context c,NativeConverter cv,File dir,File input,File out,String reader,NativeFormat target,
            JSONObject options,int count,String to,SessionPackets.Payload payload)throws IOException,InterruptedException{
        List<String> cmd=new ArrayList<>(Arrays.asList("-hide_banner","-nostdin","-loglevel","error","-y",
            "-protocol_whitelist","file","-threads","2","-filter_threads","2"));
        boolean images=reader.equals("png")||reader.equals("jpeg_pipe")||reader.equals("mjpeg")&&NativeSite.handler(target).equals("FFmpeg");
        if(count>1||images){
            StringBuilder manifest=new StringBuilder("ffconcat version 1.0\n");
            String suffix=reader.matches("[a-zA-Z0-9_]{1,28}")?reader:"bin";
            for(int i=0;i<count;i++){
                File src=new File(dir,"source-"+i),renamed=new File(dir,"part-"+i+"."+suffix);
                java.nio.file.Files.move(src.toPath(),renamed.toPath());
                manifest.append("file '").append(renamed.getName()).append("'\n");
                if(images)manifest.append("duration ").append(count<30?"1":"0.033333333333").append("\n");
            }
            File list=new File(dir,"inputs.ffconcat");
            java.nio.file.Files.write(list.toPath(),manifest.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            cmd.addAll(Arrays.asList("-f","concat","-safe","1","-i",list.getPath()));
        }else{
            if(reader.equals("lavfi")){
                String graph=new String(java.nio.file.Files.readAllBytes(input.toPath()),java.nio.charset.StandardCharsets.UTF_8).trim();
                cmd.addAll(Arrays.asList("-f","lavfi","-i",graph));
            }else{
                if(NativeSite.handler(target).equals("FFmpeg"))cmd.addAll(Arrays.asList("-f",reader.equals("png")?"png_pipe":reader));
                if(payload!=null && payload.rate>0)cmd.addAll(Arrays.asList("-ar",String.valueOf(payload.rate),"-ac",String.valueOf(payload.channels)));
                cmd.addAll(Arrays.asList("-i",input.getPath()));
            }
        }
        int w=options.optInt("width",0),h=options.optInt("height",0);
        if (requiresAudio(target)) cmd.add("-vn");
        else if(w>0||h>0)cmd.addAll(Arrays.asList("-vf","scale="+(w>0?w:-2)+":"+(h>0?h:-2)));
        if(target.mime.equals("video/mp4"))cmd.addAll(Arrays.asList("-pix_fmt","yuv420p"));
        if(to.equals("dvd")||to.equals("vcd"))cmd.addAll(Arrays.asList("-target",to.equals("dvd")?"ntsc-dvd":"pal-vcd"));
        if(to.equals("asf"))cmd.addAll(Arrays.asList("-b:v","15M","-b:a","192k"));
        if(to.equals("aac"))to="adts";
        for(String[] arg:new String[][]{{"fps","-r"},{"sampleRate","-ar"},{"channels","-ac"},{"videoBitrate","-b:v"},{"audioBitrate","-b:a"},
                {"videoCodec","-c:v"},{"audioCodec","-c:a"}}){
            if(!options.has(arg[0]))continue;
            String value=options.optString(arg[0]);
            if(arg[0].endsWith("Bitrate"))value+="k";
            if(arg[0].endsWith("Codec"))value=encoder(value);
            cmd.addAll(Arrays.asList(arg[1],value));
        }
        cmd.addAll(Arrays.asList("-strict","experimental","-threads","2","-f",to));
        List<String> fixes=new ArrayList<>();
        for(;;){
            List<String> attempt=new ArrayList<>(cmd);attempt.addAll(fixes);attempt.add(out.getPath());
            try{SiteTools.command(c,cv,dir,"ffmpeg",out,attempt.toArray(new String[0]));return;}
            catch(IOException error){
                String log=String.valueOf(error.getMessage());
                String divisor=match(log,"(?:not divisible by|width and height must be a multiple of) (\\d+)");
                String size=match(log,"Valid sizes are [^\\n]*?(\\d+x\\d+)(?:\\s*\\n|\\s*$)");
                String rate=match(log,"Only (\\d+)Hz sample rate supported");
                if(rate==null)rate=match(log,"does not support that sample rate, choose from \\((\\d+)");
                if(divisor!=null&&!fixes.contains("-vf")){
                    String pad="pad=ceil(iw/"+divisor+")*"+divisor+":ceil(ih/"+divisor+")*"+divisor;
                    int idx=cmd.indexOf("-vf");fixes.addAll(Arrays.asList("-vf",(idx<0?"":cmd.get(idx+1)+",")+pad));
                }else if(size!=null&&!fixes.contains("-s"))fixes.addAll(Arrays.asList("-s",size));
                else if(rate!=null&&!fixes.contains("-ar"))fixes.addAll(Arrays.asList("-ar",rate));
                else if(log.contains("Only mono supported")&&!fixes.contains("-ac"))fixes.addAll(Arrays.asList("-ac","1"));
                else throw error;
            }
        }
    }
    private static String match(String text,String pattern){
        java.util.regex.Matcher m=java.util.regex.Pattern.compile(pattern).matcher(text);
        return m.find()?m.group(1):null;
    }
}
