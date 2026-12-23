package org.offlineconvert.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemClock;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

/** Only the registry client can open a network socket. WebView runs from a fixed local generation. */
final class EngineStore {
    static final String BUILTIN="a69b70e1e7b24d34d687e30ba6ec000cccac455f68c285754181ffe8dfebb46e";
    static final String REVISION="ea2d70e4111939bf691e8e4950d56e420de66b37";
    private static final String BASE="https://ghcr.io/v2/p2r3/convert/";
    private static final String ACCEPT="application/vnd.oci.image.index.v1+json, application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.list.v2+json, application/vnd.docker.distribution.manifest.v2+json";
    private static final Object CHECK_LOCK=new Object();
    private static boolean checking;
    private final Context ctx;
    private final SharedPreferences p;
    private final ConnectivityManager connectivity;
    private final File root;
    final boolean bundledOnly;
    final String current;
    boolean trial;

    EngineStore(Context c){
        ctx=c.getApplicationContext();
        p=ctx.getSharedPreferences("engine",0);
        connectivity=ctx.getSystemService(ConnectivityManager.class);
        root=new File(ctx.getNoBackupFilesDir(),"engines");
        bundledOnly=ctx.checkSelfPermission(android.Manifest.permission.INTERNET)
                !=android.content.pm.PackageManager.PERMISSION_GRANTED;
        if(bundledOnly){
            current=BUILTIN;
            return;
        }
        root.mkdirs();
        String active=p.getString("active",BUILTIN);
        synchronized(CHECK_LOCK){
            String interrupted=p.getString("trial",null);
            if(interrupted!=null){
                result(p.edit().remove("pending").remove("trial").putString("rejected",interrupted),"incompatible").commit();
            }
            String pending=p.getString("pending",null);
            if(pending!=null && !checking && dir(pending).isDirectory() &&
                    p.edit().putString("trial",pending).putString("status","testing").commit()){
                current=pending;
                trial=true;
            }else{
                current=active.equals(BUILTIN)||dir(active).isDirectory()?active:BUILTIN;
                if(!checking){
                    if(pending!=null){
                        result(p.edit().remove("pending"),"failed").commit();
                    }else if(inProgress(status())){
                        result(p.edit(),"interrupted").apply();
                    }
                }
            }
        }
    }

    private File dir(String id){return new File(root,id.matches("[0-9a-f]{64}")?id:"unknown");}
    boolean auto(){return p.getBoolean("auto",true);}
    void auto(boolean b){p.edit().putBoolean("auto",b).apply();}
    boolean wifiOnly(){return p.getBoolean("wifiOnly",false);}
    void wifiOnly(boolean b){p.edit().putBoolean("wifiOnly",b).apply();}
    boolean pending(){return p.contains("pending")&&!p.contains("trial");}
    String revision(){if(bundledOnly)return REVISION;return p.getString("revision."+current,REVISION);}
    String status(){return p.getString("status","");}
    long resultTime(){return p.getLong("resultTime",0);}
    void observe(SharedPreferences.OnSharedPreferenceChangeListener listener){p.registerOnSharedPreferenceChangeListener(listener);}
    void unobserve(SharedPreferences.OnSharedPreferenceChangeListener listener){p.unregisterOnSharedPreferenceChangeListener(listener);}
    static boolean inProgress(String state){return "checking".equals(state)||"downloading".equals(state)||"testing".equals(state);}
    private SharedPreferences.Editor result(SharedPreferences.Editor edit,String state){
        return edit.putString("status",state).putLong("resultTime",System.currentTimeMillis());
    }
    void healthy(){
        if(trial && result(p.edit().putString("previous",p.getString("active",BUILTIN)).putString("active",current)
                .remove("pending").remove("trial").remove("rejected"),"applied").commit())trial=false;
    }
    void reject(){
        if(trial){
            result(p.edit().remove("pending").remove("trial").putString("rejected",current),"incompatible").commit();
            trial=false;
        }
    }
    void bundled(){
        result(p.edit().putString("active",BUILTIN).putString("rejected",current)
                .remove("pending").remove("trial").putBoolean("auto",false),"bundled").commit();
    }
    InputStream open(String path)throws IOException{
        if(current.equals(BUILTIN))return ctx.getAssets().open("convert/"+path);
        return new FileInputStream(new File(dir(current),path));
    }

    private static final class UpdateFailure extends IOException {
        final String state;
        UpdateFailure(String state){super(state);this.state=state;}
    }
    private void requireNetwork(Network network)throws UpdateFailure{
        NetworkCapabilities cap=network==null?null:connectivity.getNetworkCapabilities(network);
        if(cap==null||!cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)||
                !cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))throw new UpdateFailure("offline");
        if(wifiOnly()&&(!cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)||
                cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)))throw new UpdateFailure("wifi_required");
    }
    void check(boolean manual){
        if(bundledOnly)return;
        synchronized(CHECK_LOCK){
            if(checking||p.contains("trial"))return;
            long now=System.currentTimeMillis(),last=p.getLong("lastCheck",0);
            if(!manual && (!auto()||pending()||(now>=last&&now-last<12L*3600*1000)))return;
            Network network=connectivity==null?null:connectivity.getActiveNetwork();
            try{requireNetwork(network);}
            catch(UpdateFailure e){if(manual)result(p.edit(),e.state).apply();return;}
            checking=true;
            p.edit().putLong("lastCheck",now).putString("status","checking").apply();
            new Thread(()->runCheck(network,manual),"offline-engine-update").start();
        }
    }

    private void runCheck(Network network,boolean manual){
        File staging=new File(root,"incoming");
        String state="failed";
        try{
            state=checkRegistry(network,manual,staging);
        }catch(UpdateFailure e){state=e.state;}
        catch(SocketTimeoutException e){state="timeout";}
        catch(UnknownHostException|SocketException e){state="network";}
        catch(Exception e){state="failed";}
        finally{
            remove(staging);
            synchronized(CHECK_LOCK){
                checking=false;
                result(p.edit(),state).apply();
            }
        }
    }

    private String checkRegistry(Network network,boolean manual,File staging)throws Exception{
        JSONObject auth=readJson(network,"https://ghcr.io/token?service=ghcr.io&scope=repository:p2r3/convert:pull",null,null);
        String token=auth.getString("token");
        JSONObject manifest=readJson(network,BASE+"manifests/latest",token,null);
        if(manifest.has("manifests")){
            JSONArray variants=manifest.getJSONArray("manifests");String hash=null;
            for(int i=0;i<variants.length();i++){
                JSONObject item=variants.getJSONObject(i),platform=item.optJSONObject("platform");
                if(platform!=null&&"linux".equals(platform.optString("os"))&&"amd64".equals(platform.optString("architecture"))){hash=digest(item);break;}
            }
            if(hash==null)throw new IOException("platform");
            manifest=readJson(network,BASE+"manifests/"+hash,token,hash);
        }
        String config=digest(manifest.getJSONObject("config"));
        JSONObject image=readJson(network,BASE+"blobs/"+config,token,config);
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
        if(!manual&&!auto())return "paused";
        if(current.equals(key)){
            p.edit().remove("pending").apply();
            return "current";
        }
        if(!manual && key.equals(p.getString("rejected","")))return "incompatible";
        File dest=dir(key);
        if(!dest.isDirectory()){
            long bytes=web.getLong("size");if(bytes<=0||bytes>OciLayer.MAX_BYTES)throw new IOException("size");
            String active=p.getString("active",BUILTIN);
            for(File older:children(root))if(!older.getName().equals(current)&&!older.getName().equals(active)&&!older.getName().equals(p.getString("pending",""))&&!older.equals(staging))remove(older);
            if(root.getUsableSpace()<bytes+bytes/2+32L*1024*1024)return "space";
            remove(staging);if(!staging.mkdirs())throw new IOException("directory");
            p.edit().putString("status","downloading").apply();
            try(InputStream raw=request(network,BASE+"blobs/"+hash,token)){OciLayer.unpack(raw,staging,hash);}
            if(!staging.renameTo(dest))throw new IOException("commit");
        }
        if(!manual&&!auto())return "paused";
        if(!p.edit().putString("pending",key).putString("revision."+key,revision).commit())throw new IOException("settings");
        return "ready";
    }
    private static String digest(JSONObject d)throws Exception{
        String s=d.getString("digest");if(!s.matches("sha256:[0-9a-f]{64}"))throw new IOException("digest");return s;
    }
    static File[] children(File f){File[] a=f.listFiles();return a==null?new File[0]:a;}
    static void remove(File f){if(f.isDirectory())for(File entry:children(f))remove(entry);f.delete();}

    private InputStream request(Network network,String address,String token)throws IOException{
        URL url=new URL(address);
        for(int i=0;i<6;i++){
            requireNetwork(network);
            if(!url.getProtocol().equals("https") || url.getUserInfo()!=null)throw new IOException("https");
            HttpURLConnection c=(HttpURLConnection)network.openConnection(url);
            try{
                c.setConnectTimeout(10000);c.setReadTimeout(45000);c.setUseCaches(false);c.setInstanceFollowRedirects(false);
                c.setRequestProperty("Accept",ACCEPT);c.setRequestProperty("User-Agent","Convert-Offline-Android/1.2.2");
                if("ghcr.io".equals(url.getHost())&&url.getPort()==-1&&token!=null)c.setRequestProperty("Authorization","Bearer "+token);
                int code=c.getResponseCode();
                if(code==200){
                    return new FilterInputStream(c.getInputStream()){
                        private long nextCheck;
                        @Override public int read(byte[] b,int off,int len)throws IOException{
                            long now=SystemClock.elapsedRealtime();
                            if(now>=nextCheck){requireNetwork(network);nextCheck=now+1000;}
                            return super.read(b,off,len);
                        }
                        @Override public void close()throws IOException{try{super.close();}finally{c.disconnect();}}
                    };
                }
                if(code==429)throw new UpdateFailure("rate");
                String next=c.getHeaderField("Location");
                if(code<300||code>399||next==null)throw new UpdateFailure("server");
                url=new URL(url,next);
            }catch(IOException|RuntimeException e){c.disconnect();throw e;}
            c.disconnect();
        }
        throw new UpdateFailure("server");
    }
    private JSONObject readJson(Network n,String url,String token,String digest)throws Exception{
        try(InputStream in=request(n,url,token);ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] b=new byte[16384];int k;while((k=in.read(b))!=-1){
                if(out.size()+k>4*1024*1024)throw new IOException("metadata size");out.write(b,0,k);}
            byte[] data=out.toByteArray();if(digest!=null)OciLayer.check(data,digest);
            return new JSONObject(new String(data,StandardCharsets.UTF_8));
        }
    }
}
