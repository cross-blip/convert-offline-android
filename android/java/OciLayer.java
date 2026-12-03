package org.offlineconvert.android;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Reads only regular files and directories from the web distribution COPY layer. */
final class OciLayer {
    private static final String PREFIX="usr/share/nginx/html/convert/";
    static final long MAX_BYTES=2500L*1024*1024;
    static String hex(byte[] raw){
        final char[] digits="0123456789abcdef".toCharArray(),out=new char[raw.length*2];
        for(int i=0;i<raw.length;i++){int v=raw[i]&255;out[2*i]=digits[v>>>4]; out[2*i+1]=digits[v&15];}
        return new String(out);
    }
    static void check(byte[] body,String digest)throws Exception{
        if(!digest.equals("sha256:"+hex(MessageDigest.getInstance("SHA-256").digest(body))))throw new IOException("digest");
    }
    private static String field(byte[] bytes,int start,int len){
        int end=start;while(end<start+len && bytes[end]!=0)end++;
        return new String(bytes,start,end-start,StandardCharsets.UTF_8);
    }
    private static long length(byte[] h,int off,int count)throws IOException{
        String s=field(h,off,count).trim();if(s.isEmpty())return 0;
        try{return Long.parseLong(s,8);}catch(NumberFormatException e){throw new IOException("tar length",e);}
    }
    private static void transfer(InputStream in,OutputStream out,long length,byte[] b)throws IOException{
        while(length>0){int n=in.read(b,0,(int)Math.min(b.length,length));if(n<0)throw new EOFException();
            if(out!=null)out.write(b,0,n);length-=n;}
    }
    static void unpack(InputStream raw,File dest,String digest)throws Exception{
        if(!digest.matches("sha256:[a-f0-9]{64}"))throw new IOException("digest format");
        MessageDigest sha=MessageDigest.getInstance("SHA-256");
        Set<String> seen=new HashSet<>();long total=0;int entries=0;
        try(DigestInputStream hashed=new DigestInputStream(raw,sha);
            DataInputStream tar=new DataInputStream(new GZIPInputStream(hashed,65536))){
            byte[] h=new byte[512],buf=new byte[65536];
            while(true){
                tar.readFully(h);int sum=0;for(byte x:h)sum+=x&255;
                if(sum==0)break;
                int checkSum=sum;for(int i=148;i<156;i++)checkSum+=32-(h[i]&255);
                if(checkSum!=length(h,148,8)||++entries>50000)throw new IOException("tar header");
                String path=field(h,0,100),pre=field(h,345,155);
                if(!pre.isEmpty())path=pre+"/"+path;
                if(path.startsWith("./"))path=path.substring(2);
                int type=h[156];long size=length(h,124,12);
                if(size<0 || size>MAX_BYTES-total || (type!='5'&&type!='0'&&type!=0))throw new IOException("unsupported layer entry");
                total+=size;
                if(path.startsWith(PREFIX)){
                    String rel=path.substring(PREFIX.length());
                    if(rel.endsWith("/"))rel=rel.substring(0,rel.length()-1);
                    if(!rel.isEmpty()){
                        if(rel.contains("\\")||rel.startsWith("/")||Arrays.asList(rel.split("/",-1)).stream().anyMatch(x->x.isEmpty()||x.equals("..")||x.equals(".")))throw new IOException("unsafe path");
                        File f=new File(dest,rel);
                        if(type=='5'){
                            if(size!=0 || (!f.isDirectory()&&!f.mkdirs()))throw new IOException("directory");
                        }else{
                            if(!seen.add(rel))throw new IOException("duplicate");
                            File parent=f.getParentFile();if(!parent.isDirectory()&&!parent.mkdirs())throw new IOException("directory");
                            try(OutputStream out=new BufferedOutputStream(new FileOutputStream(f))){transfer(tar,out,size,buf);}
                        }
                    }else transfer(tar,null,size,buf);
                }else{
                    if(type!='5'||size!=0)throw new IOException("unexpected layer layout");
                }
                transfer(tar,null,(512-size%512)%512,buf);
            }
            while(tar.read(buf)!=-1){} // Include gzip trailer and any buffered tar padding.
            while(hashed.read(buf)!=-1){}
        }
        if(!digest.equals("sha256:"+hex(sha.digest())))throw new IOException("layer digest");
        if(!seen.contains("index.html") || !seen.contains("cache.json"))throw new IOException("incomplete engine");
    }
}
