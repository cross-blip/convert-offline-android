package org.offlineconvert.android;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.ViewGroup;
import android.webkit.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class Main extends Activity {
    private static final int PICK=10,SAVE=11,TREE=12;
    private static final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private WebView web;private WebMessagePort port;private ValueCallback<Uri[]> picker;
    private EngineStore engine;private InputFiles input;private boolean closed,healthy,backPending;
    private volatile OutputFile writer;
    private volatile Uri tree;
    private Uri lastFolder;
    private String folderId;
    private int waitingId;private WebMessagePort waitingPort;
    private String requestedName;private long requestedSize;
    private JSONArray incoming;private String incomingId;private int shareSerial;
    private final BroadcastReceiver probe=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){if(!closed&&!isFinishing())setResultCode(getTaskId());}
    };
    private File trialMarker;
    private final LinkedHashMap<String,Saved> saved=new LinkedHashMap<>();
    private static class Saved {final Uri uri;final String type,name;Saved(Uri u,String t,String n){uri=u;type=t;name=n;}}
    String t(String en,String tr){return "tr".equals(getResources().getConfiguration().getLocales().get(0).getLanguage())?tr:en;}
    private void notice(String s){if(!closed)Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    private boolean alive(WebMessagePort source){return !closed&&source!=null&&source==port;}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);setResult(RESULT_OK);engine=new EngineStore(this);input=new InputFiles(this);
        IntentFilter probeFilter=new IntentFilter(Start.PROBE);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(probe,probeFilter,Start.PRIVATE_PERMISSION,null,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(probe,probeFilter,Start.PRIVATE_PERMISSION,null);
        trialMarker=new File(getNoBackupFilesDir(),"testing-converter");
        if(engine.trial){try{trialMarker.createNewFile();}catch(IOException ignored){}}else trialMarker.delete();
        io.execute(()->OutputFile.recover(getApplicationContext()));
        receiveIntent(getIntent());makeWeb();
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::back);
        engine.check(false,s->{});
    }
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);receiveIntent(intent);}
    @SuppressWarnings("deprecation") private void receiveIntent(Intent intent){
        if(intent==null)return;String action=intent.getAction();
        if(!Intent.ACTION_SEND.equals(action)&&!Intent.ACTION_SEND_MULTIPLE.equals(action))return;
        LinkedHashSet<Uri> uris=new LinkedHashSet<>();
        try{
            if(Intent.ACTION_SEND.equals(action)){Object u=intent.getParcelableExtra(Intent.EXTRA_STREAM);if(u instanceof Uri)uris.add((Uri)u);}
            else {ArrayList<?> list=intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);if(list!=null)for(Object u:list)if(u instanceof Uri)uris.add((Uri)u);}
            ClipData clip=intent.getClipData();if(clip!=null)for(int i=0;i<clip.getItemCount();i++)uris.add(clip.getItemAt(i).getUri());
        }catch(RuntimeException ignored){}
        uris.removeIf(u->u==null||!"content".equals(u.getScheme()));if(uris.isEmpty())return;
        int serial=++shareSerial;
        boolean persist=(intent.getFlags()&Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)!=0;
        io.execute(()->{
            try{JSONArray rows=input.add(new ArrayList<>(uris),persist,true);
                main.post(()->{if(!closed&&serial==shareSerial){incoming=rows;incomingId=UUID.randomUUID().toString();signalInbox();}});
            }catch(Exception e){main.post(()->notice(t("Could not read the shared file.","Paylaşılan dosya okunamadı.")));}
        });
        // Do not re-import an already consumed share when the activity is recreated.
        setIntent(new Intent(this,Main.class));
    }
    private void signalInbox(){
        if(port!=null&&healthy&&incoming!=null)
            web.evaluateJavascript("window.ConvertAndroid && ConvertAndroid.inbox()",null);
    }
    private void makeWeb(){
        LocalSite site=new LocalSite(engine,getAssets(),input);
        try{web=new WebView(this);}catch(RuntimeException unavailable){fallback();return;}
        setContentView(web);
        WebSettings s=web.getSettings();s.setJavaScriptEnabled(true);s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);s.setAllowContentAccess(false);s.setBlockNetworkLoads(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);s.setUseWideViewPort(true);s.setBuiltInZoomControls(true);s.setDisplayZoomControls(false);
        ServiceWorkerController sw=ServiceWorkerController.getInstance();
        sw.getServiceWorkerWebSettings().setBlockNetworkLoads(true);
        sw.setServiceWorkerClient(new ServiceWorkerClient(){@Override public WebResourceResponse shouldInterceptRequest(WebResourceRequest r){return LocalSite.missing();}});
        web.setWebViewClient(new WebViewClient(){
            @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest r){return site.serve(r);}
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){
                String u=r.getUrl().toString();
                if(r.hasGesture()&&r.isForMainFrame()&&(u.equals("https://github.com/p2r3/convert")||u.equals("https://youtu.be/btUbcsTbVA8")))
                    try{startActivity(new Intent(Intent.ACTION_VIEW,r.getUrl()));}catch(ActivityNotFoundException ignored){}
                return true;
            }
            @Override public void onPageStarted(WebView v,String url,android.graphics.Bitmap icon){reset();}
            @Override public void onPageFinished(WebView v,String url){if(!closed&&LocalSite.START.equals(url)&&port==null)connect();}
            @Override public boolean onRenderProcessGone(WebView v,RenderProcessGoneDetail d){
                reset();ViewGroup parent=(ViewGroup)v.getParent();if(parent!=null)parent.removeView(v);v.destroy();web=null;
                if(!closed){if(engine.trial){engine.reject();recreate();}else fallback();}return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient(){
            @Override public boolean onShowFileChooser(WebView v,ValueCallback<Uri[]> callback,FileChooserParams params){
                if(picker!=null){callback.onReceiveValue(null);return true;}picker=callback;
                try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,params.getMode()==FileChooserParams.MODE_OPEN_MULTIPLE),PICK);}
                catch(ActivityNotFoundException e){picker=null;callback.onReceiveValue(null);}
                return true;
            }
        });
        web.loadUrl(LocalSite.START);
        main.postDelayed(()->{
            if(closed||isFinishing()||healthy||web==null)return;
            if(engine.trial){engine.reject();recreate();return;}
            new AlertDialog.Builder(this)
                .setMessage(t("The full converter is taking longer to start. You can keep waiting or convert an image now.",
                              "Tam dönüştürücünün açılması beklenenden uzun sürdü. Bekleyebilir veya şimdi bir görsel dönüştürebilirsin."))
                .setNegativeButton(t("Keep waiting","Bekle"),null)
                .setPositiveButton(t("Convert an image","Görsel dönüştür"),(dialog,which)->fallback()).show();
        },120000);
    }
    private void fallback(){
        if(closed||isFinishing())return;
        setResult(Start.BASIC);finish();
    }
    private void reset(){
        healthy=false;
        if(port!=null){port.close();port=null;}
        waitingPort=null;tree=null;saved.clear();io.execute(this::abortWriter);
    }
    private void abortWriter(){if(writer!=null){writer.abort();writer=null;}}
    private void connect(){
        WebMessagePort[] pair=web.createWebMessageChannel();port=pair[0];
        port.setWebMessageCallback(new WebMessagePort.WebMessageCallback(){
            @Override public void onMessage(WebMessagePort source,WebMessage m){if(alive(source))handle(source,m.getData());}
        });
        web.postWebMessage(new WebMessage("convert-offline",new WebMessagePort[]{pair[1]}),Uri.parse(LocalSite.ORIGIN));
    }
    private void reply(WebMessagePort source,int id,String state,Object data){
        main.post(()->{if(alive(source))source.postMessage(new WebMessage(new JSONArray().put(id).put(state).put(data).toString()));});
    }
    private void handle(WebMessagePort source,String data){
        final JSONArray a;final int id;final String op;
        try{a=new JSONArray(data);id=a.getInt(0);op=a.getString(1);}catch(Exception e){return;}
        try{
            switch(op){
                case "hello":reply(source,id,"ok",engine.trial);return;
                case "ready":healthy=true;engine.healthy();trialMarker.delete();reply(source,id,"ok","");signalInbox();return;
                case "incompatible":if(engine.trial){engine.reject();recreate();}return;
                case "inbox":reply(source,id,"ok",incoming==null?JSONObject.NULL:new JSONObject().put("id",incomingId).put("files",incoming));return;
                case "accepted":if(incoming!=null&&a.optString(2).equals(incomingId)){input.accepted(incoming);incoming=null;}reply(source,id,"ok","");return;
                case "settings":settings();reply(source,id,"ok","");return;
                case "view":case "share":reply(source,id,launchSaved(op,a.getJSONArray(2))?"ok":"unavailable","");return;
                case "clearSaved":saved.clear();reply(source,id,"ok","");return;
                case "folder":
                    if(waitingPort!=null||writer!=null){reply(source,id,"busy","");return;}
                    tree=null;pick(source,id,new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),TREE);return;
                case "endFolder":tree=null;reply(source,id,"ok","");return;
                case "open":
                    if(waitingPort!=null||writer!=null){reply(source,id,"busy","");return;}
                    String name=OutputFile.clean(a.getString(2));long size=a.getLong(3);
                    if(size<0)throw new IOException();
                    if(a.optBoolean(4)){
                        Uri folder=tree;if(folder==null)throw new IOException();
                        io.execute(()->openTarget(source,id,null,name,size,folder));
                    }else{
                        requestedName=name;requestedSize=size;
                        pick(source,id,new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                .setType(OutputFile.mime(name)).putExtra(Intent.EXTRA_TITLE,name),SAVE);
                    }return;
                default:break;
            }
            io.execute(()->{
                try{
                    switch(op){
                        case "refs":reply(source,id,"ok",input.retain(a.getJSONArray(2),a.getString(3)));break;
                        case "reconcile":input.reconcile(a.getString(2));reply(source,id,"ok","");break;
                        case "forget":input.forget(a.getString(2));reply(source,id,"ok","");break;
                        case "chunk":if(writer==null)throw new IOException();writer.append(a.getString(2));reply(source,id,"ok","");break;
                        case "finish":
                            if(writer==null)throw new IOException();
                            OutputFile done=writer;done.finish();writer=null;
                            String key=UUID.randomUUID().toString();
                            main.post(()->{if(alive(source)){saved.put(key,new Saved(done.uri,done.type,done.name));
                                reply(source,id,"saved",new JSONArray().put(key).put(done.name));}});break;
                        case "abort":abortWriter();reply(source,id,"ok","");break;
                        default:reply(source,id,"unknown","");
                    }
                }catch(Exception e){if(op.equals("chunk")||op.equals("finish"))abortWriter();reply(source,id,"error","");}
            });
        }catch(Exception e){reply(source,id,"error","");}
    }
    private void openTarget(WebMessagePort source,int id,Uri u,String name,long size,Uri folder){
        try{
            if(writer!=null)throw new IOException("busy");
            if(folder!=null)u=OutputFile.create(this,folder,name,OutputFile.mime(name));
            writer=new OutputFile(this,u,name,size,folder);
            reply(source,id,"ok","");
        }catch(Exception e){reply(source,id,"write-error","");}
    }
    private void pick(WebMessagePort source,int id,Intent intent,int code){
        waitingPort=source;waitingId=id;
        try{startActivityForResult(intent,code);}catch(ActivityNotFoundException e){waitingPort=null;reply(source,id,"picker-error","");}
    }
    @Override protected void onActivityResult(int code,int status,Intent data){
        super.onActivityResult(code,status,data);
        if(code==PICK && picker!=null){
            ValueCallback<Uri[]> cb=picker;picker=null;LinkedHashSet<Uri> list=new LinkedHashSet<>();
            if(status==RESULT_OK&&data!=null){
                if(data.getClipData()!=null)for(int i=0;i<data.getClipData().getItemCount();i++)list.add(data.getClipData().getItemAt(i).getUri());
                else list.add(data.getData());
            }
            list.removeIf(u->u==null||!"content".equals(u.getScheme()));
            if(list.isEmpty()){cb.onReceiveValue(null);return;}
            ArrayList<Uri> uris=new ArrayList<>(list);
            boolean persist=(data.getFlags()&Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)!=0;
            io.execute(()->{
                try{input.add(uris,persist,false);}catch(Exception ignored){}
                main.post(()->{if(!closed)cb.onReceiveValue(uris.toArray(new Uri[0]));});
            });return;
        }
        if((code==TREE||code==SAVE)&&waitingPort!=null){
            WebMessagePort source=waitingPort;int id=waitingId;waitingPort=null;
            Uri u=status==RESULT_OK&&data!=null?data.getData():null;
            if(u==null||!"content".equals(u.getScheme())){reply(source,id,"cancelled","");return;}
            if(code==TREE){
                if(!u.equals(lastFolder)){lastFolder=u;folderId=UUID.randomUUID().toString();}
                tree=u;reply(source,id,"ok",folderId);
            }
            else{String name=requestedName;long size=requestedSize;io.execute(()->openTarget(source,id,u,name,size,null));}
        }
    }
    private boolean launchSaved(String op,JSONArray keys)throws JSONException{
        ArrayList<Uri> uris=new ArrayList<>();String type=null;
        for(int i=0;i<keys.length();i++){Saved s=saved.get(keys.getString(i));if(s==null)return false;
            uris.add(s.uri);type=type==null||type.equals(s.type)?s.type:"*/*";}
        if(uris.isEmpty())return false;
        boolean share="share".equals(op);Intent i;
        if(!share)i=new Intent(Intent.ACTION_VIEW).setDataAndType(uris.get(0),type);
        else if(uris.size()==1)i=new Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM,uris.get(0));
        else i=new Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM,uris);
        ClipData clip=ClipData.newRawUri("file",uris.get(0));for(int n=1;n<uris.size();n++)clip.addItem(new ClipData.Item(uris.get(n)));
        i.setClipData(clip);i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{startActivity(share?Intent.createChooser(i,t("Share","Paylaş")):i);return true;}
        catch(ActivityNotFoundException|SecurityException e){return false;}
    }
    private String updateText(String s){
        switch(s){case "current":return t("Engine is up to date.","Motor güncel.");
            case "ready":return t("Update ready for next launch.","Güncelleme bir sonraki açılış için hazır.");
            case "checking":return t("Checking…","Denetleniyor…");
            case "busy":case "downloading":return t("Checking or downloading…","Denetleniyor veya indiriliyor…");
            case "wifi":return t("Connect to Wi-Fi to check.","Denetlemek için Wi-Fi’a bağlan.");
            case "failed":return t("Update could not be verified or downloaded.","Güncelleme doğrulanamadı veya indirilemedi.");
            case "space":return t("More free storage is needed.","Güncelleme için boş alan yetersiz.");
            case "incompatible":return t("Incompatible update skipped.","Uyumsuz güncelleme atlandı.");
            default:return "";}
    }
    private void settings(){
        LinearLayout l=new LinearLayout(this);l.setOrientation(1);int pad=(int)(20*getResources().getDisplayMetrics().density);l.setPadding(pad,pad,pad,0);
        TextView version=new TextView(this);version.setText("Convert Offline 1.2.1 · "+engine.revision().substring(0,8));l.addView(version);
        Switch toggle=new Switch(this);toggle.setText(t("Auto-update on Wi-Fi","Wi-Fi’da otomatik güncelle"));toggle.setChecked(engine.auto());l.addView(toggle);
        TextView detail=new TextView(this);detail.setText(updateText(engine.status()));l.addView(detail);
        EngineStore.Report listener=s->main.post(()->{if(!closed)detail.setText(updateText(s));});
        toggle.setOnCheckedChangeListener((v,on)->{engine.auto(on);if(on)engine.check(false,listener);});
        Button check=new Button(this);check.setText(t("Check on Wi-Fi now","Wi-Fi’da şimdi denetle"));check.setOnClickListener(v->engine.check(true,listener));l.addView(check);
        if(engine.pending()){
            Button apply=new Button(this);apply.setText(t("Restart to apply update","Güncellemeyi uygulamak için yeniden başlat"));
            apply.setOnClickListener(v->new AlertDialog.Builder(this)
                .setMessage(t("The converter will restart. Finish saving your results first.","Dönüştürücü yeniden başlayacak. Önce sonuçlarını kaydet."))
                .setNegativeButton(t("Cancel","Vazgeç"),null).setPositiveButton(t("Restart","Yeniden başlat"),(d,n)->recreate()).show());l.addView(apply);
        }
        if(!engine.current.equals(EngineStore.BUILTIN)){
            Button b=new Button(this);b.setText(t("Use bundled engine on next launch","Sonraki açılışta APK’daki motoru kullan"));b.setOnClickListener(v->{engine.bundled();toggle.setChecked(false);detail.setText(t("Restart to apply.","Uygulamayı yeniden açtığında etkinleşecek."));});l.addView(b);
        }
        new AlertDialog.Builder(this).setTitle(t("Offline app settings","Çevrimdışı uygulama ayarları")).setView(l).setPositiveButton(t("Done","Tamam"),null).show();
    }
    @Override public void onBackPressed(){back();}
    private void back(){
        if(closed||backPending)return;if(web==null){finish();return;}backPending=true;
        web.evaluateJavascript("Boolean(window.ConvertAndroid&&ConvertAndroid.back())",s->{backPending=false;if(!closed&&!"true".equals(s))finish();});
    }
    @Override protected void onDestroy(){
        closed=true;unregisterReceiver(probe);main.removeCallbacksAndMessages(null);
        if(picker!=null){picker.onReceiveValue(null);picker=null;}
        reset();if(web!=null){ViewGroup p=(ViewGroup)web.getParent();if(p!=null)p.removeView(web);web.destroy();}
        super.onDestroy();
    }
}
