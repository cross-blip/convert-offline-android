package org.offlineconvert.android;

import java.io.*;
import java.nio.file.Files;
import java.util.Arrays;

public final class SessionPacketsCheck {
    public static void main(String[] args)throws Exception{
        File root=new File(args[0]),ts=new File(root,"source.ts"),rtp=new File(root,"capture.rtp"),restored=new File(root,"restored.ts");
        SessionPackets.wrapTransport(ts,rtp);
        String sdp=SessionPackets.description();
        File sap=new File(root,"announcement.sap");SessionPackets.announcement(sap,sdp);
        String parsed=SessionPackets.readDescription(sap,true);
        if(!sdp.equals(parsed))throw new AssertionError("SAP/SDP mismatch");
        SessionPackets.Payload payload=SessionPackets.unpack(rtp,restored,parsed);
        if(!payload.format.equals("mpegts")||!Arrays.equals(Files.readAllBytes(ts.toPath()),Files.readAllBytes(restored.toPath())))
            throw new AssertionError("MPEG-TS packet capture lost data");
        byte[] datagram={(byte)0xb1,96,0,1,0,0,0,1,0,0,0,4,0,0,0,5,0,1,0,1,0,0,0,7,10,20,30,2,2};
        File audio=new File(root,"pcmu.raw");Files.write(rtp.toPath(),datagram);
        payload=SessionPackets.unpack(rtp,audio,"v=0\r\nm=audio 5004 RTP/AVP 96\r\na=rtpmap:96 PCMU/8000\r\n");
        if(!payload.format.equals("mulaw")||payload.rate!=8000||!Arrays.equals(new byte[]{10,20,30},Files.readAllBytes(audio.toPath())))
            throw new AssertionError("RTP padding/extension/CSRC or SDP codec mapping failed");
        System.out.println("PASS MPEG-TS/RTP packet round trip, SAP/SDP round trip and dynamic G.711 payload");
    }
}
