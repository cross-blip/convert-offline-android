package org.offlineconvert.android;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.webkit.MimeTypeMap;
import org.json.JSONObject;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.io.*;
import java.util.*;

/** Streams to the selected provider. An existing nonempty/unknown destination alone gets a backup. */
final class OutputFile {
    private final Context context;
    final Uri uri;
    final String type;
    String name;
    final long expected;
    private long written;
    private OutputStream stream;
    private final boolean created;
    private final boolean durable;
    private File backup;
    private boolean committed;
    private final Lease lease;
    private final File state;
    private static File directory(Context c)throws IOException{
        File d=new File(c.getNoBackupFilesDir(),"pending-saves");
        if(!d.isDirectory()&&!d.mkdirs()&&!d.isDirectory())throw new IOException("save directory");
        return d;
    }
    // Both Android activities use the same small lock file, including across process restarts.
    private static final class Lease implements Closeable{
        final RandomAccessFile file;final FileLock lock;
        Lease(File dir)throws IOException{
            file=new RandomAccessFile(new File(dir,"session.lock"),"rw");FileLock acquired;
            try{acquired=file.getChannel().tryLock();}catch(IOException|OverlappingFileLockException e){file.close();throw new IOException("busy",e);}
            if(acquired==null){file.close();throw new IOException("busy");}lock=acquired;
        }
        public void close(){try{lock.release();}catch(IOException ignored){}try{file.close();}catch(IOException ignored){}}
    }
    static String clean(String s){
        String n=s.replaceAll("[\\p{Cntrl}/\\\\]","_").trim();
        return n.isEmpty()||n.equals(".")||n.equals("..")?"converted":n;
    }
    static String mime(String name){
        String ext=name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        String s=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return s==null?"application/octet-stream":s;
    }
    static Uri create(Context c, Uri tree, String label,String type)throws IOException{
        Uri parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
        Uri u=DocumentsContract.createDocument(c.getContentResolver(),parent,type,label);
        if(u==null)throw new IOException("create");return u;
    }
    static void copy(InputStream in,OutputStream out)throws IOException{
        byte[] buf=new byte[65536];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);
    }
    private static void rollback(Context c,Uri u,boolean fresh,File backup)throws Exception{
        if(fresh){if(!DocumentsContract.deleteDocument(c.getContentResolver(),u))throw new IOException("delete");return;}
        if(backup!=null && !backup.isFile())throw new IOException("missing backup");
        try(OutputStream out=c.getContentResolver().openOutputStream(u,"rwt")){
            if(out==null)throw new IOException("restore");
            if(backup!=null)try(InputStream in=new FileInputStream(backup)){copy(in,out);}
        }
    }
    private static JSONObject record(File state)throws Exception{
        try(InputStream in=new FileInputStream(state);ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[4096];int n;
            while((n=in.read(buf))!=-1){if(out.size()+n>131072)throw new IOException("journal");out.write(buf,0,n);}
            return new JSONObject(out.toString("UTF-8"));
        }
    }
    private static File[] records(File dir){
        File[] files=dir.listFiles((d,n)->n.endsWith(".state"));return files==null?new File[0]:files;
    }
    private static void releaseIfUnused(Context c,File dir,Uri uri,boolean durable){
        if(!durable)return;
        for(File f:records(dir))try{if(record(f).optString("grant").equals(uri.toString()))return;}catch(Exception ignored){return;}
        release(c,uri,true);
    }
    private static boolean repair(Context c,File f){
        if(!f.exists())return true;
        try{
            JSONObject j=record(f);String b=j.optString("backup","");
            File prior=b.isEmpty()?null:new File(c.getFilesDir(),b);
            rollback(c,Uri.parse(j.getString("uri")),j.getBoolean("fresh"),prior);
            if(!f.delete())return false;
            if(prior!=null)prior.delete();
            releaseIfUnused(c,f.getParentFile(),Uri.parse(j.getString("grant")),j.optBoolean("durable"));
            return true;
        }catch(Exception e){return false;}
    }
    static void recover(Context c){
        try{File dir=directory(c);
            try(Lease held=new Lease(dir)){
                Set<String> backups=new HashSet<>();
                for(File state:records(dir))if(!repair(c,state))backups.add(record(state).optString("backup"));
                File[] orphans=c.getFilesDir().listFiles((d,n)->n.startsWith("convert-prior-")&&n.endsWith(".bak"));
                if(orphans!=null)for(File f:orphans)if(!backups.contains(f.getName()))f.delete();
            }
        }catch(Exception ignored){}
    }
    private static void register(File state,String metadata)throws IOException{
        File tmp=new File(state.getParentFile(),"next.tmp");
        try(FileOutputStream out=new FileOutputStream(tmp)){out.write(metadata.getBytes(StandardCharsets.UTF_8));out.getFD().sync();}
        if(!tmp.renameTo(state))throw new IOException("journal");
    }
    static boolean take(Context c,Uri u){
        try{c.getContentResolver().takePersistableUriPermission(u,Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            return true;}catch(RuntimeException e){return false;}
    }
    static void release(Context c,Uri u,boolean durable){
        if(durable)try{c.getContentResolver().releasePersistableUriPermission(u,Intent.FLAG_GRANT_WRITE_URI_PERMISSION);}catch(Exception ignored){}
    }
    private final Uri grant;
    OutputFile(Context c,Uri target,String label,long length,Uri tree)throws Exception{
        if(length<0 || !"content".equals(target.getScheme()))throw new IOException("destination");
        context=c;uri=target;name=label;expected=length;created=tree!=null;grant=created?tree:target;
        File dir=directory(c);
        String key=OciLayer.hex(MessageDigest.getInstance("SHA-256").digest(target.toString().getBytes(StandardCharsets.UTF_8)));
        state=new File(dir,key+".state");lease=new Lease(dir);
        if(!repair(c,state)){lease.close();throw new IOException("destination has a pending write");}
        type=mime(label);long prior=-1;
        try(Cursor cursor=c.getContentResolver().query(target,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)){
            if(cursor!=null&&cursor.moveToFirst()){
                if(!cursor.isNull(0))name=cursor.getString(0);if(!cursor.isNull(1))prior=cursor.getLong(1);
            }
        }catch(RuntimeException ignored){}
        durable=take(c,grant);
        boolean journal=false;
        try{
            if(!created && prior!=0){
                backup=File.createTempFile("convert-prior-",".bak",c.getFilesDir());
                try(InputStream in=c.getContentResolver().openInputStream(target);OutputStream out=new FileOutputStream(backup)){
                    if(in==null)throw new IOException("read original");copy(in,out);
                }
            }
            String entry=new JSONObject().put("uri",uri.toString()).put("fresh",created)
                .put("grant",grant.toString()).put("durable",durable).put("backup",backup==null?"":backup.getName()).toString();
            register(state,entry);
            journal=true;
            stream=c.getContentResolver().openOutputStream(target,"rwt");
            if(stream==null)throw new IOException("open");
        }catch(Exception e){
            if(journal)repair(c,state);
            else {
                if(created)try{rollback(c,uri,true,null);}catch(Exception ignored){}
                if(backup!=null)backup.delete();releaseIfUnused(c,dir,grant,durable);
            }
            lease.close();
            throw e;
        }
    }
    void append(String data)throws IOException{
        if(data.length()>262144)throw new IOException("chunk");
        byte[] bytes=Base64.decode(data,Base64.NO_WRAP);
        if(bytes.length>expected-written)throw new IOException("size");
        stream.write(bytes);written+=bytes.length;
    }
    OutputStream encoderStream(){return stream;}
    void finishEncoded()throws IOException{commit();}
    void finish()throws IOException{
        if(written!=expected)throw new IOException("incomplete");
        commit();
    }
    private void commit()throws IOException{
        stream.close();stream=null;
        if(!state.delete())throw new IOException("journal");
        committed=true;if(backup!=null)backup.delete();
        releaseIfUnused(context,state.getParentFile(),grant,durable);lease.close();
    }
    void abort(){
        if(stream!=null)try{stream.close();}catch(IOException ignored){}
        stream=null;if(!committed){repair(context,state);lease.close();}
    }
}
