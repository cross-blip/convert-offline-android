package org.offlineconvert.android;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.WebResourceResponse;
import org.json.*;
import java.io.*;
import java.util.*;

/** Only URIs explicitly provided by the picker or by Android's sharing flow are exposed. */
final class InputFiles {
    private final Context context;
    private final ContentResolver resolver;
    private final String startupJob;
    private final Map<String,Entry> files = new LinkedHashMap<>();
    private final Set<String> pendingShares=new HashSet<>();
    private final Map<String,Entry> recent = new LinkedHashMap<>();
    private static final class Entry {
        Uri uri; String key, name, mime; long size; boolean canPersist,durable;
        JSONObject description() throws JSONException {
            return new JSONObject().put("key",key).put("name",name).put("size",size).put("type",mime);
        }
    }
    InputFiles(Context ctx) {
        context=ctx.getApplicationContext(); resolver=context.getContentResolver();
        startupJob=prefs().getString("job",null);
        try {
            JSONArray stored=new JSONArray(prefs().getString("refs","[]"));
            Set<Uri> retained=new HashSet<>();
            for(int i=0;i<stored.length();i++){
                JSONObject item=stored.getJSONObject(i); Entry e=new Entry();
                e.key=item.getString("key"); e.uri=Uri.parse(item.getString("uri"));
                e.size=item.getLong("size");e.mime=item.getString("type");e.name=item.getString("name");e.durable=true;
                files.put(e.key,e);retained.add(e.uri);
            }
            // Older versions could take read grants before a conversion was ever started.
            releaseUnreferenced(retained);
        } catch(JSONException ignored){}
    }
    private void releaseUnreferenced(Set<Uri> retained){
        for(UriPermission p:resolver.getPersistedUriPermissions()){
            if(p.isReadPermission()&&!retained.contains(p.getUri())){
                try{resolver.releasePersistableUriPermission(p.getUri(),Intent.FLAG_GRANT_READ_URI_PERMISSION);}
                catch(SecurityException ignored){}
            }
        }
    }
    private SharedPreferences prefs(){return context.getSharedPreferences("input-grants",0);}
    synchronized JSONArray add(List<Uri> uris,boolean permitPersistent,boolean shared) throws JSONException {
        JSONArray list=new JSONArray();
        if(shared){
            for(String old:pendingShares){
                Entry e=files.remove(old);recent.remove(old);
                if(e!=null && e.durable && files.values().stream().noneMatch(v->v.durable&&v.uri.equals(e.uri))){
                    try{resolver.releasePersistableUriPermission(e.uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
                }
            }
            pendingShares.clear();
        }
        for(Uri u:uris){
            if(u==null || !"content".equals(u.getScheme()) || u.getAuthority()==null)continue;
            Entry e=new Entry();e.uri=u;e.key=UUID.randomUUID().toString();e.size=-1;e.name=null;
            try(Cursor c=resolver.query(u,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)){
                if(c!=null && c.moveToFirst()){ e.name=c.getString(0);if(!c.isNull(1))e.size=c.getLong(1); }
            }catch(RuntimeException ignored){}
            if(e.name==null || e.name.trim().isEmpty())e.name="file";
            try {e.mime=resolver.getType(u);}catch(RuntimeException ignored){}
            if(e.mime==null)e.mime="";
            e.canPersist=permitPersistent;
            files.put(e.key,e);recent.put(e.key,e);if(shared)pendingShares.add(e.key);list.put(e.description());
        }
        return list;
    }
    synchronized void accepted(JSONArray rows){
        for(int i=0;i<rows.length();i++){JSONObject row=rows.optJSONObject(i);if(row!=null)pendingShares.remove(row.optString("key"));}
    }
    synchronized JSONArray retain(JSONArray wanted,String job) throws JSONException {
        JSONArray tokens=new JSONArray(), keep=new JSONArray();
        Set<String> keepKeys=new HashSet<>();Set<Uri> keepUris=new HashSet<>();
        for(int i=0;i<wanted.length();i++){
            JSONObject spec=wanted.getJSONObject(i);Entry hit=null;
            for(Entry e:files.values()){
                if(pendingShares.contains(e.key)||!e.name.equals(spec.getString("name")) || (e.size>=0 && e.size!=spec.getLong("size")))continue;
                if(hit!=null && !hit.uri.equals(e.uri)){hit=null;break;}
                hit=e;
            }
            if(hit!=null&&hit.canPersist&&!hit.durable){
                try{resolver.takePersistableUriPermission(hit.uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);hit.durable=true;}
                catch(SecurityException ignored){}
            }
            if(hit==null || !hit.durable){tokens.put(JSONObject.NULL);continue;}
            tokens.put(hit.key);keep.put(hit.description().put("uri",hit.uri.toString()));
            keepKeys.add(hit.key);keepUris.add(hit.uri);
        }
        if(!prefs().edit().putString("refs",keep.toString()).putString("job",job).commit()){
            Set<Uri> retained=new HashSet<>();
            for(Entry e:files.values())if(e.durable&&!recent.containsKey(e.key))retained.add(e.uri);
            releaseUnreferenced(retained);
            for(Entry e:recent.values())e.durable=retained.contains(e.uri);
            throw new IllegalStateException("input references");
        }
        // Fetched input bytes are now in the converter. Keep only approved checkpoint URIs.
        recent.keySet().retainAll(pendingShares);
        for(Entry e:recent.values())if(e.durable)keepUris.add(e.uri);
        releaseExcept(keepKeys,keepUris);
        return tokens;
    }
    private void releaseExcept(Set<String> keepKeys,Set<Uri> keepUris){
        for(Iterator<Entry> it=files.values().iterator();it.hasNext();){
            Entry e=it.next();if(keepKeys.contains(e.key)||recent.containsKey(e.key))continue;
            if(e.durable && !keepUris.contains(e.uri)){
                try{resolver.releasePersistableUriPermission(e.uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
            }
            it.remove();
        }
    }
    synchronized void forget(String job){
        if(!job.equals(prefs().getString("job","")))return;
        if(!prefs().edit().remove("job").remove("refs").commit())return;
        Set<Uri> inUse=new HashSet<>();for(Entry e:recent.values())inUse.add(e.uri);
        releaseExcept(Collections.emptySet(),inUse);
    }
    synchronized void reconcile(String recoveredJob){
        // Android may have saved the grants immediately before WebView was stopped.
        if(startupJob!=null&&!startupJob.equals(recoveredJob))forget(startupJob);
    }
    WebResourceResponse open(String token){
        Entry e;synchronized(this){e=files.get(token);}
        if(e!=null)try{
            InputStream in=resolver.openInputStream(e.uri);
            if(in!=null)return new WebResourceResponse("application/octet-stream",null,200,"OK",
                Collections.singletonMap("Cache-Control","no-store"),in);
        }catch(Exception ignored){}
        return LocalSite.missing();
    }
}
