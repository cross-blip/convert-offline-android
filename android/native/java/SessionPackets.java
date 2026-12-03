package org.offlineconvert.android;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.*;
import java.util.zip.InflaterInputStream;

/** Offline RTP packet captures and IETF SAP/SDP session descriptions. */
final class SessionPackets {
    private SessionPackets(){}
    static final class Payload {
        final String format;final int rate,channels;
        Payload(String format,int rate,int channels){this.format=format;this.rate=rate;this.channels=channels;}
    }
    static boolean kind(String value){return "rtp".equals(value)||"sap".equals(value)||"sdp".equals(value);}
    private static void interrupted()throws InterruptedIOException{
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Session conversion interrupted");
    }
    static String description(){
        return "v=0\r\no=- 1 1 IN IP4 127.0.0.1\r\ns=Convert Offline\r\nc=IN IP4 239.255.0.1/1\r\nt=0 0\r\nm=video 5004 RTP/AVP 33\r\na=rtpmap:33 MP2T/90000\r\n";
    }
    private static void checkSdp(String s)throws IOException{
        if(!s.startsWith("v=0")||!Pattern.compile("(?m)^m=\\S+\\s+\\d+").matcher(s).find())throw new IOException("Invalid SDP session description");
    }
    static String readDescription(File f,boolean sap)throws IOException{
        if(f.length()>(1<<20))throw new IOException("Session description exceeds 1 MiB");
        byte[] bytes=Files.readAllBytes(f.toPath());int start=0;
        if(sap){
            if(bytes.length<9||(bytes[0]&0xe0)!=0x20||(bytes[0]&0x06)!=0)throw new IOException("Invalid, deleted or encrypted SAP announcement");
            start=4+((bytes[0]&0x10)!=0?16:4)+(bytes[1]&255)*4;
            if(start>=bytes.length)throw new IOException("Truncated SAP announcement");
            if((bytes[0]&1)!=0){
                try(InputStream in=new InflaterInputStream(new ByteArrayInputStream(bytes,start,bytes.length-start));ByteArrayOutputStream out=new ByteArrayOutputStream()){
                    byte[] buffer=new byte[4096];int n;
                    while((n=in.read(buffer))!=-1){if(out.size()+n>(1<<20))throw new IOException("Oversized SAP description");out.write(buffer,0,n);}
                    bytes=out.toByteArray();start=0;
                }
            }
            if(bytes[start]!='v'){
                int zero=start;while(zero<bytes.length&&bytes[zero]!=0)zero++;
                if(zero==bytes.length||!new String(bytes,start,zero-start,StandardCharsets.US_ASCII).equalsIgnoreCase("application/sdp"))
                    throw new IOException("SAP announcement does not contain SDP");
                start=zero+1;
            }
        }
        String s=new String(bytes,start,bytes.length-start,StandardCharsets.UTF_8).trim();
        checkSdp(s);return s+"\r\n";
    }
    static void announcement(File f,String s)throws IOException{
        checkSdp(s);byte[] body=s.getBytes(StandardCharsets.UTF_8);
        try(DataOutputStream out=new DataOutputStream(new FileOutputStream(f))){
            out.writeByte(0x20);out.writeByte(0);out.writeShort(s.hashCode()&65535);out.writeInt(0x7f000001);
            out.writeBytes("application/sdp");out.writeByte(0);out.write(body);
        }
    }
    private static long pcr(byte[] p,int size,long fallback){
        for(int i=0;i+188<=size;i+=188){
            if((p[i]&255)!=0x47)continue;
            if((p[i+3]&32)!=0&&(p[i+4]&255)>=7&&(p[i+5]&16)!=0)
                return ((p[i+6]&255L)<<25)|((p[i+7]&255L)<<17)|((p[i+8]&255L)<<9)|((p[i+9]&255L)<<1)|((p[i+10]&255L)>>>7);
        }
        return fallback;
    }
    static void wrapTransport(File transport,File capture)throws IOException{
        try(InputStream in=new BufferedInputStream(new FileInputStream(transport));DataOutputStream out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(capture)))){
            out.writeBytes("#!rtpplay1.0 239.255.0.1/5004\n");
            out.writeInt(0);out.writeInt(0);out.writeInt(0x7f000001);out.writeShort(5004);out.writeShort(0);
            byte[] data=new byte[7*188];int seq=0;long time=-1,first=-1;
            for(;;){
                interrupted();int used=0,n;
                while(used<data.length&&(n=in.read(data,used,data.length-used))!=-1)used+=n;
                if(used==0)break;
                if(used%188!=0||data[0]!=0x47)throw new IOException("Invalid MPEG transport stream");
                time=pcr(data,used,time);if(time>=0&&first<0)first=time;
                long stamp=first<0?0:((time-first)&0x1ffffffffL);
                out.writeShort(used+20);out.writeShort(used+12);out.writeInt((int)(stamp/90));
                out.writeByte(0x80);out.writeByte(33);out.writeShort(seq++);out.writeInt((int)stamp);out.writeInt(0x436f6e76);out.write(data,0,used);
            }
            if(seq==0)throw new IOException("No RTP media packets");
        }
    }
    private static Payload payload(int pt,String s)throws IOException{
        String codec="";int rate=0,ch=1;
        Matcher m=Pattern.compile("(?im)^a=rtpmap:"+pt+"\\s+([^/\\s]+)/(\\d+)(?:/(\\d+))?").matcher(s);
        if(m.find()){codec=m.group(1).toUpperCase(Locale.ROOT);rate=Integer.parseInt(m.group(2));if(m.group(3)!=null)ch=Integer.parseInt(m.group(3));}
        if(codec.isEmpty())switch(pt){
            case 0:codec="PCMU";break;case 3:codec="GSM";break;case 8:codec="PCMA";break;case 9:codec="G722";break;
            case 10:case 11:codec="L16";rate=44100;ch=pt==10?2:1;break;case 14:codec="MPA";break;case 18:codec="G729";break;case 33:codec="MP2T";break;
        }
        switch(codec){
            case "MP2T":return new Payload("mpegts",0,0);
            case "MPA":return new Payload("mp3",0,0);
            case "H264":return new Payload("h264",0,0);
            case "PCMA":return new Payload("alaw",rate>0?rate:8000,ch);
            case "PCMU":return new Payload("mulaw",rate>0?rate:8000,ch);
            case "L16":return new Payload("s16be",rate,ch);
            case "L24":return new Payload("s24be",rate,ch);
            case "GSM":return new Payload("gsm",0,0);
            case "G722":return new Payload("g722",0,0);
            case "G729":return new Payload("g729",0,0);
            default:throw new IOException("Unsupported or unidentified RTP payload "+pt+". Select its SDP or SAP description together with the capture.");
        }
    }
    private static final byte[] ANNEX_B={0,0,0,1};
    private static void h264(OutputStream out,byte[] p,int a,int end)throws IOException{
        int kind=p[a]&31;
        if(kind>0&&kind<24){out.write(ANNEX_B);out.write(p,a,end-a);return;}
        if(kind==24){
            int i=a+1;while(i+2<=end){int len=((p[i]&255)<<8)|(p[i+1]&255);i+=2;if(len==0||i+len>end)throw new IOException("Damaged H.264 RTP aggregate");
                out.write(ANNEX_B);out.write(p,i,len);i+=len;}return;
        }
        if(kind==28&&a+2<=end){
            if((p[a+1]&128)!=0){out.write(ANNEX_B);out.write((p[a]&0xe0)|(p[a+1]&31));}
            out.write(p,a+2,end-a-2);return;
        }
        throw new IOException("Unsupported H.264 RTP packetization");
    }
    static Payload unpack(File capture,File raw,String description)throws IOException{
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(capture)));OutputStream out=new BufferedOutputStream(new FileOutputStream(raw))){
            in.mark(260);int first=in.read();in.reset();boolean dump=first=='#';
            if(dump){
                StringBuilder line=new StringBuilder();int b;
                while((b=in.read())!=-1&&b!='\n'&&line.length()<256)line.append((char)b);
                if(!line.toString().startsWith("#!rtpplay1.0 ")||b!='\n')throw new IOException("Unrecognized RTP capture header");
                byte[] header=new byte[16];in.readFully(header);
            }else if(capture.length()>65535)throw new IOException("Use an rtpdump capture to preserve RTP packet boundaries");
            Payload format=null;int chosen=-1,stream=0;
            for(;;){
                interrupted();int len;
                if(dump){
                    int hi=in.read();if(hi<0)break;len=((hi<<8)|in.readUnsignedByte())-8;
                    int plen=in.readUnsignedShort();in.readInt();
                    if(len<=0||len>65535||plen!=0&&plen!=len)throw new IOException("Truncated RTP capture");
                    if(plen==0){byte[] control=new byte[len];in.readFully(control);continue;}
                }else len=(int)capture.length();
                byte[] p=new byte[len];in.readFully(p);
                if(len<12||(p[0]&0xc0)!=128)throw new IOException("Invalid RTP datagram");
                int pt=p[1]&127,ssrc=(p[8]<<24)|((p[9]&255)<<16)|((p[10]&255)<<8)|(p[11]&255);
                if(chosen<0){chosen=pt;stream=ssrc;format=payload(pt,description);
                    if(format.format.equals("h264")){
                        Matcher m=Pattern.compile("sprop-parameter-sets=([A-Za-z0-9+/=,]+)").matcher(description);
                        if(m.find())for(String v:m.group(1).split(",")){out.write(ANNEX_B);out.write(Base64.getDecoder().decode(v));}
                    }
                }
                if(chosen==pt&&stream==ssrc){
                    int a=12+4*(p[0]&15),end=len;
                    if((p[0]&16)!=0){if(a+4>end)throw new IOException("Invalid RTP extension");a+=4+4*(((p[a+2]&255)<<8)|(p[a+3]&255));}
                    if((p[0]&32)!=0)end-=p[len-1]&255;
                    if(format.format.equals("mp3"))a+=4;
                    if(a>=end)throw new IOException("Invalid RTP payload boundaries");
                    if(format.format.equals("h264"))h264(out,p,a,end);else out.write(p,a,end-a);
                }
                if(!dump)break;
            }
            if(format==null)throw new IOException("Capture contains no RTP media");return format;
        }
    }
}
