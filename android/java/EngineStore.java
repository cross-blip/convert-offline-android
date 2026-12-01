package org.offlineconvert.android;

import android.content.*;
import android.net.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/** Only the registry client can open a network socket. WebView runs from a fixed local generation. */
final class EngineStore {
    static final String BUILTIN="a69b70e1e7b24d34d687e30ba6ec000cccac455f68c285754181ffe8dfebb46e";
    static final String REVISION="ea2d70e4111939bf691e8e4950d56e420de66b37";
    private static final String BASE="https://ghcr.io/v2/p2r3/convert/";
    private static final String ACCEPT="application/vnd.oci.image.index.v1+json, application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.list.v2+json, application/vnd.docker.distribution.manifest.v2+json";
    private static final AtomicBoolean checking=new AtomicBoolean();
    private final Context ctx;
    private final SharedPreferences p;
    private final File root;
    final String current;
    boolean trial;
    EngineStore(Context c){
        ctx=c.getApplicationContext();p=ctx.getSharedPreferences("engine",0);
        root=new File(ctx.getNoBackupFilesDir(),"engines");root.mkdirs();
        String active=p.getString("active",BUILTIN);
        String interrupted=p.getString("trial",null);
        if(interrupted!=null)p.edit().remove("pending").remove("trial").putString("rejected",interrupted).putString("status","incompatible").commit();
        String pending=p.getString("pending",null);
        if(pending!=null && dir(pending).isDirectory() && p.edit().putString("trial",pending).commit()){
            current=pending;trial=true;
        }else current=active.equals(BUILTIN)||dir(active).isDirectory()?active:BUILTIN;
    }
    private File dir(String id){return new File(root,id.matches("[0-9a-f]{64}")?id:"unknown");}
    boolean auto(){return p.getBoolean("auto",true);}
    void auto(boolean b){p.edit().putBoolean("auto",b).apply();}
    boolean pending(){return p.contains("pending")&&!trial;}
    String revision(){return p.getString("revision."+current,REVISION);}
    String status(){return p.getString("status","");}
    void healthy(){
        if(trial && p.edit().putString("previous",p.getString("active",BUILTIN)).putString("active",current)
            .remove("pending").remove("trial").remove("rejected").putString("status","current").commit())trial=false;
    }
    void reject(){
        if(trial){p.edit().remove("pending").remove("trial").putString("rejected",current).putString("status","incompatible").commit();trial=false;}
    }
    void bundled(){p.edit().putString("active",BUILTIN).putString("rejected",current).remove("pending").remove("trial").putBoolean("auto",false).commit();}
    InputStream open(String path)throws IOException{
        if(current.equals(BUILTIN))return ctx.getAssets().open("convert/"+path);
        return new FileInputStream(new File(dir(current),path));
    }
    interface Report {void status(String state);}
    private void report(String value,Report observer){p.edit().putString("status",value).apply();observer.status(value);}
    private Network wifi(){
        ConnectivityManager cm=ctx.getSystemService(ConnectivityManager.class);Network n=cm==null?null:cm.getActiveNetwork();if(n==null)return null;
        NetworkCapabilities cap=cm.getNetworkCapabilities(n);
        return cap!=null&&cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)&&cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)?n:null;
    }
    void check(boolean manual,Report listener){
        Network net=wifi();
        if(net==null){if(manual)report("wifi",listener);return;}
        long now=System.currentTimeMillis(),last=p.getLong("lastCheck",0);
        if(!manual && (!auto() || (now>=last && now-last<12L*3600*1000)))return;
        if(!checking.compareAndSet(false,true)){listener.status("busy");return;}
        new Thread(()->{
            File staging=new File(root,"incoming");
            try{
                p.edit().putLong("lastCheck",now).apply();report("checking",listener);
                JSONObject auth=readJson(net,"https://ghcr.io/token?service=ghcr.io&scope=repository:p2r3/convert:pull",null,null);
                String token=auth.getString("token");
                JSONObject manifest=readJson(net,BASE+"manifests/latest",token,null);
                if(manifest.has("manifests")){
                    JSONArray variants=manifest.getJSONArray("manifests");String hash=null;
                    for(int i=0;i<variants.length();i++){
                        JSONObject item=variants.getJSONObject(i),platform=item.optJSONObject("platform");
                        if(platform!=null&&"linux".equals(platform.optString("os"))&&"amd64".equals(platform.optString("architecture"))){hash=digest(item);break;}
                    }
                    if(hash==null)throw new IOException("platform");
                    manifest=readJson(net,BASE+"manifests/"+hash,token,hash);
                }
                String config=digest(manifest.getJSONObject("config"));
                JSONObject image=readJson(net,BASE+"blobs/"+config,token,config);
                JSONObject labels=image.getJSONObject("config").getJSONObject("Labels");
                if(!"https://github.com/p2r3/convert".equalsIgnoreCase(labels.getString("org.opencontainers.image.source")))throw new IOException("source");
                String revision=labels.getString("org.opencontainers.image.revision");
                if(!revision.matches("[0-9a-f]{40}"))throw new IOException("revision");
                JSONArray history=image.getJSONArray("history"),layers=manifest.getJSONArray("layers");
                int index=0;JSONObject web=null;
                for(int i=0;i<history.length();i++){
                    JSONObject h=history.getJSONObject(i);if(h.optBoolean("empty_layer"))continue;
                    JSONObject l=layers.getJSONObject(index++);
                    if(h.optString("created_by").contains("COPY /app/dist /usr/share/nginx/html/convert"))web=l;
                }
                if(web==null||index!=layers.length())throw new IOException("web layer");
                String hash=digest(web),key=hash.substring(7);
                if(current.equals(key)){p.edit().putLong("lastCheck",now).apply();report("current",listener);return;}
                if(!manual && key.equals(p.getString("rejected",""))){report("incompatible",listener);return;}
                File dest=dir(key);
                if(!dest.isDirectory()){
                    if(!manual&&!auto())throw new InterruptedIOException();
                    long bytes=web.getLong("size");if(bytes<=0||bytes>OciLayer.MAX_BYTES)throw new IOException("size");
                    String active=p.getString("active",BUILTIN);
                    for(File older:children(root))if(!older.getName().equals(current)&&!older.getName().equals(active)&&!older.getName().equals(p.getString("pending",""))&&!older.equals(staging))remove(older);
                    if(root.getUsableSpace()<bytes+bytes/2+32L*1024*1024){report("space",listener);return;}
                    remove(staging);if(!staging.mkdirs())throw new IOException("directory");
                    report("downloading",listener);
                    try(InputStream raw=request(net,BASE+"blobs/"+hash,token)){OciLayer.unpack(raw,staging,hash);}
                    if(!staging.renameTo(dest))throw new IOException("commit");
                }
                if(!manual&&!auto())return;
                if(!p.edit().putString("pending",key).putString("revision."+key,revision).putLong("lastCheck",now).commit())throw new IOException("settings");
                report("ready",listener);
            }catch(Exception e){report("failed",listener);}
            finally{remove(staging);checking.set(false);}
        },"offline-engine-update").start();
    }
    private static String digest(JSONObject d)throws Exception{
        String s=d.getString("digest");if(!s.matches("sha256:[0-9a-f]{64}"))throw new IOException("digest");return s;
    }
    static File[] children(File f){File[] a=f.listFiles();return a==null?new File[0]:a;}
    static void remove(File f){if(f.isDirectory())for(File entry:children(f))remove(entry);f.delete();}
    private static InputStream request(Network n,String address,String token)throws Exception{
        URL url=new URL(address);
        for(int i=0;i<6;i++){
            if(!url.getProtocol().equals("https") || url.getUserInfo()!=null)throw new IOException("https");
            HttpURLConnection c=(HttpURLConnection)n.openConnection(url);
            c.setConnectTimeout(10000);c.setReadTimeout(45000);c.setUseCaches(false);c.setInstanceFollowRedirects(false);
            c.setRequestProperty("Accept",ACCEPT);c.setRequestProperty("User-Agent","Convert-Offline-Android/1.2.1");
            if("ghcr.io".equals(url.getHost())&&url.getPort()==-1&&token!=null)c.setRequestProperty("Authorization","Bearer "+token);
            int code=c.getResponseCode();
            if(code==200){
                InputStream in=c.getInputStream();return new FilterInputStream(in){public void close()throws IOException{try{super.close();}finally{c.disconnect();}}};
            }
            String next=c.getHeaderField("Location");c.disconnect();
            if(code<300||code>399||next==null)throw new IOException("HTTP "+code);
            url=new URL(url,next);
        }
        throw new IOException("redirects");
    }
    private static JSONObject readJson(Network n,String url,String token,String digest)throws Exception{
        try(InputStream in=request(n,url,token);ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] b=new byte[16384];int k;while((k=in.read(b))!=-1){
                if(out.size()+k>4*1024*1024)throw new IOException("metadata size");out.write(b,0,k);}
            byte[] data=out.toByteArray();if(digest!=null)OciLayer.check(data,digest);
            return new JSONObject(new String(data,StandardCharsets.UTF_8));
        }
    }
}
