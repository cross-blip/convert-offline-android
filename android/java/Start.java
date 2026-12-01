package org.offlineconvert.android;

import android.app.*;
import android.content.*;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.*;
import android.webkit.WebView;
import java.io.File;
import java.util.ArrayList;

/** Keeps the Android file-sharing session alive if the system WebView stops its host process. */
public final class Start extends Activity {
    static final String PROBE="org.offlineconvert.android.ACTIVE_CONVERTER";
    static final String PRIVATE_PERMISSION="org.offlineconvert.android.permission.HANDOFF";
    static final int BASIC=RESULT_FIRST_USER,RETRY=BASIC+1;
    private static final int WEB=21,IMAGE=22;
    private boolean retriedTrial;
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        if(state!=null){retriedTrial=state.getBoolean("retried");return;}
        sendOrderedBroadcast(new Intent(PROBE).setPackage(getPackageName()),PRIVATE_PERMISSION,new BroadcastReceiver(){
            @Override public void onReceive(Context c,Intent i){
                if(isFinishing()||isDestroyed())return;
                int taskId=getResultCode();
                if(taskId>=0&&forward(taskId))return;
                if(provider().equals(getPreferences(0).getString("failedProvider",null)))image();
                else full();
            }
        },null,-1,null,null);
    }
    private String provider(){
        try{PackageInfo p=WebView.getCurrentWebViewPackage();if(p!=null)return p.packageName+"@"+p.getLongVersionCode();}
        catch(RuntimeException ignored){}return "unavailable";
    }
    private Intent conversion(){
        Intent src=getIntent(),out=new Intent(this,Main.class);String action=src.getAction();
        if(!Intent.ACTION_SEND.equals(action)&&!Intent.ACTION_SEND_MULTIPLE.equals(action))return out;
        out.setAction(action).setType(src.getType()).setClipData(src.getClipData());
        try{
            if(Intent.ACTION_SEND.equals(action)){
                Object u=src.getParcelableExtra(Intent.EXTRA_STREAM);
                if(u instanceof Uri)out.putExtra(Intent.EXTRA_STREAM,(Uri)u);
            }else{
                ArrayList<Uri> uris=src.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if(uris!=null)out.putParcelableArrayListExtra(Intent.EXTRA_STREAM,uris);
            }
            out.addFlags(src.getFlags()&(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION));
        }catch(RuntimeException ignored){}
        return out;
    }
    private boolean forward(int taskId){
        try{
            ActivityManager am=getSystemService(ActivityManager.class);
            for(ActivityManager.AppTask task:am.getAppTasks())if(task.getTaskInfo().id==taskId){
                task.startActivity(this,conversion().addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT|Intent.FLAG_ACTIVITY_SINGLE_TOP),null);
                task.moveToFront();finish();return true;
            }
        }catch(RuntimeException ignored){}
        return false;
    }
    private void full(){startActivityForResult(conversion(),WEB);}
    private void image(){
        Intent src=conversion(),i=new Intent(this,ImageTool.class);
        if(src.getType()!=null&&src.getType().startsWith("image/"))try{
            Uri u=null;
            if(Intent.ACTION_SEND.equals(src.getAction()))u=src.getParcelableExtra(Intent.EXTRA_STREAM);
            else if(Intent.ACTION_SEND_MULTIPLE.equals(src.getAction())){
                ArrayList<Uri> items=src.getParcelableArrayListExtra(Intent.EXTRA_STREAM);if(items!=null&&!items.isEmpty())u=items.get(0);
            }
            if(u==null&&src.getClipData()!=null&&src.getClipData().getItemCount()>0)u=src.getClipData().getItemAt(0).getUri();
            if(u!=null&&"content".equals(u.getScheme()))i.setData(u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }catch(RuntimeException ignored){}
        startActivityForResult(i,IMAGE);
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==WEB && (result==RESULT_CANCELED||result==BASIC)){
            File trial=new File(getNoBackupFilesDir(),"testing-converter");
            if(result==RESULT_CANCELED&&!retriedTrial&&trial.isFile()){
                retriedTrial=true;trial.delete();full();return;
            }
            getPreferences(0).edit().putString("failedProvider",provider()).apply();image();return;
        }
        if(code==IMAGE && result==RETRY){
            getPreferences(0).edit().remove("failedProvider").apply();full();return;
        }
        finish();
    }
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putBoolean("retried",retriedTrial);}
}
