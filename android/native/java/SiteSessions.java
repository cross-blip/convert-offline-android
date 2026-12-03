package org.offlineconvert.android;

import android.content.Context;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

final class SiteSessions {
    private SiteSessions(){}
    static List<NativePipeline.Result> convert(Context c,NativeConverter cv,File dir,String from,
            NativeFormat target,List<String> names,JSONObject options)throws IOException,InterruptedException{
        String to=NativeSite.codec(target),sdp=null,base=OutputFile.clean(names.get(0));
        int dot=base.lastIndexOf('.');
        if(dot>0)base=base.substring(0,dot);
        boolean sourceSession=SessionPackets.kind(from),writeCapture=to.equals("rtp")||to.equals("sap");
        File capture=null,input=new File(dir,"source-0");
        SessionPackets.Payload payload=null;
        int count=names.size();
        if(sourceSession){
            for(int i=0;i<names.size();i++){
                String ext=NativeFormat.extensionOf(names.get(i));
                if(names.size()==1&&!SessionPackets.kind(ext))ext=from;
                File staged=new File(dir,"source-"+i);
                if(ext.equals("rtp")||ext.equals("rtpdump")||ext.equals("rtpplay")){
                    if(capture!=null)throw new IOException("Select one packet capture for this session");
                    capture=staged;
                }else if(ext.equals("sdp")||ext.equals("sap"))sdp=SessionPackets.readDescription(staged,ext.equals("sap"));
            }
            if(capture==null){
                if(sdp!=null&&to.equals("sap")){
                    File result=new File(dir,"announcement.sap");SessionPackets.announcement(result,sdp);
                    return Collections.singletonList(new NativePipeline.Result(result,base+".sap"));
                }
                throw new IOException("SDP/SAP dosyası medya paketlerini içermez. İlgili RTP kaydını da seçip dosyaları birlikte dönüştür.");
            }
            input=new File(dir,"captured-media");payload=SessionPackets.unpack(capture,input,sdp==null?"":sdp);
            count=1;from=payload.format;
        }
        File result=new File(dir,writeCapture?"transport.ts":"result."+target.extension);
        SiteMedia.transcode(c,cv,dir,input,result,from,target,options,count,writeCapture?"mpegts":to,payload);
        if(!writeCapture)return Collections.singletonList(new NativePipeline.Result(result,target.outputName(names.get(0))));
        File rtp=new File(dir,"output.rtp");SessionPackets.wrapTransport(result,rtp);
        if(to.equals("rtp"))return Collections.singletonList(new NativePipeline.Result(rtp,base+".rtp"));
        File sap=new File(dir,"output.sap"),desc=new File(dir,"output.sdp");
        String generated=SessionPackets.description();
        SessionPackets.announcement(sap,generated);Files.write(desc.toPath(),generated.getBytes(StandardCharsets.UTF_8));
        return Arrays.asList(new NativePipeline.Result(sap,base+".sap"),new NativePipeline.Result(desc,base+".sdp"),new NativePipeline.Result(rtp,base+".rtp"));
    }
}
