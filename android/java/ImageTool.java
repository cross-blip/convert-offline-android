package org.offlineconvert.android;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.widget.*;
import java.io.*;
import java.util.Locale;
import java.util.concurrent.*;

/** Remains usable for common image formats when the system WebView cannot start. */
public final class ImageTool extends Activity {
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private Uri source,last;private String name,lastType;
    private TextView message,file;private Spinner formats;private Button pick,save,open,share,retry;
    private boolean busy;
    private String t(String en,String tr){return "tr".equals(getResources().getConfiguration().getLocales().get(0).getLanguage())?tr:en;}
    private Button button(LinearLayout l,String label,Runnable action){Button b=new Button(this);b.setText(label);b.setOnClickListener(v->action.run());l.addView(b);return b;}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);setResult(RESULT_OK);io.execute(()->OutputFile.recover(getApplicationContext()));ScrollView scroll=new ScrollView(this);LinearLayout l=new LinearLayout(this);l.setOrientation(1);
        int pad=(int)(20*getResources().getDisplayMetrics().density);l.setPadding(pad,pad,pad,pad);scroll.addView(l);setContentView(scroll);
        TextView title=new TextView(this);title.setTextSize(23);title.setText(t("Offline image converter","Çevrimdışı görsel dönüştürücü"));l.addView(title);
        TextView why=new TextView(this);why.setText(t("The full converter could not start. You can still convert an image here.",
            "Tam dönüştürme ekranı açılamadı. Buradan görsel dönüştürebilirsin."));l.addView(why);
        pick=button(l,t("Choose image","Görsel seç"),()->launch(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE),31));
        file=new TextView(this);l.addView(file);
        formats=new Spinner(this);formats.setContentDescription(t("Output format","Çıktı biçimi"));
        formats.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"PNG","JPEG","WebP"}));l.addView(formats);
        save=button(l,t("Convert and save","Dönüştür ve kaydet"),this::chooseOutput);
        message=new TextView(this);message.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);l.addView(message);
        open=button(l,t("Open saved file","Kaydedilen dosyayı aç"),()->use(false));
        share=button(l,t("Share saved file","Kaydedilen dosyayı paylaş"),()->use(true));
        retry=button(l,t("Reopen the full converter","Tam dönüştürücüyü yeniden aç"),()->{setResult(Start.RETRY);finish();});
        Uri incoming=state==null?getIntent().getData():state.getParcelable("source");
        if(incoming!=null&&"content".equals(incoming.getScheme()))select(incoming);else controls();
    }
    private void launch(Intent i,int code){try{startActivityForResult(i,code);}catch(ActivityNotFoundException e){message.setText(t("No file picker found.","Dosya seçici bulunamadı."));}}
    private void controls(){pick.setEnabled(!busy);formats.setEnabled(!busy);save.setEnabled(!busy&&source!=null);retry.setEnabled(!busy);
        open.setVisibility(last==null?8:0);share.setVisibility(last==null?8:0);}
    private void select(Uri u){
        source=u;last=null;name="image";try(Cursor c=getContentResolver().query(u,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(c!=null&&c.moveToFirst()&&!c.isNull(0))name=c.getString(0);
        }catch(Exception ignored){}file.setText(name);message.setText("");controls();
    }
    private void chooseOutput(){
        String ext=new String[]{"png","jpg","webp"}[formats.getSelectedItemPosition()];
        String base=name.replaceFirst("\\.[^.]+$","");String target=base+"."+ext;
        String type=OutputFile.mime(target);launch(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type).putExtra(Intent.EXTRA_TITLE,target),32);
    }
    private void use(boolean sharing){
        Intent i=sharing?new Intent(Intent.ACTION_SEND).setType(lastType).putExtra(Intent.EXTRA_STREAM,last):new Intent(Intent.ACTION_VIEW).setDataAndType(last,lastType);
        i.setClipData(ClipData.newRawUri("image",last));i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{startActivity(sharing?Intent.createChooser(i,null):i);}catch(ActivityNotFoundException e){message.setText(t("No compatible app.","Uygun uygulama bulunamadı."));}
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);if(result!=RESULT_OK||data==null||data.getData()==null)return;
        Uri uri=data.getData();if(!"content".equals(uri.getScheme()))return;
        if(code==31){select(uri);return;}if(code!=32||busy)return;
        int format=formats.getSelectedItemPosition();Uri in=source;busy=true;controls();message.setText(t("Converting…","Dönüştürülüyor…"));
        io.execute(()->{
            boolean ok=false;Bitmap bitmap=null;OutputFile target=null;
            try{
                BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;
                try(InputStream raw=getContentResolver().openInputStream(in)){BitmapFactory.decodeStream(raw,null,bounds);}
                if(bounds.outWidth<1||bounds.outHeight<1||(long)bounds.outWidth*bounds.outHeight*12>Runtime.getRuntime().maxMemory())throw new IOException("image size");
                try(InputStream raw=getContentResolver().openInputStream(in)){bitmap=BitmapFactory.decodeStream(raw);}
                if(bitmap==null)throw new IOException("image");
                int orientation=1;try(InputStream raw=getContentResolver().openInputStream(in)){
                    orientation=new ExifInterface(raw).getAttributeInt(ExifInterface.TAG_ORIENTATION,1);
                }catch(Exception ignored){}
                Matrix m=new Matrix();
                switch(orientation){case 2:m.setScale(-1,1);break;case 3:m.setRotate(180);break;case 4:m.setScale(1,-1);break;
                    case 5:m.setRotate(90);m.postScale(-1,1);break;case 6:m.setRotate(90);break;case 7:m.setRotate(-90);m.postScale(-1,1);break;case 8:m.setRotate(-90);break;default:break;}
                if(!m.isIdentity()){Bitmap b=Bitmap.createBitmap(bitmap,0,0,bitmap.getWidth(),bitmap.getHeight(),m,true);if(b!=bitmap){bitmap.recycle();bitmap=b;}}
                if(format==1&&bitmap.hasAlpha()){Bitmap b=Bitmap.createBitmap(bitmap.getWidth(),bitmap.getHeight(),Bitmap.Config.ARGB_8888);
                    Canvas canvas=new Canvas(b);canvas.drawColor(Color.WHITE);canvas.drawBitmap(bitmap,0,0,null);bitmap.recycle();bitmap=b;}
                String label=new String[]{"image.png","image.jpg","image.webp"}[format];target=new OutputFile(this,uri,label,Long.MAX_VALUE,null);
                Bitmap.CompressFormat codec=format==0?Bitmap.CompressFormat.PNG:format==1?Bitmap.CompressFormat.JPEG:Bitmap.CompressFormat.WEBP;
                if(!bitmap.compress(codec,90,target.encoderStream()))throw new IOException("codec");
                target.finishEncoded();ok=true;
            }catch(Exception|OutOfMemoryError ignored){}finally{if(bitmap!=null)bitmap.recycle();if(target!=null&&!ok)target.abort();}
            final boolean success=ok;runOnUiThread(()->{if(isDestroyed())return;busy=false;if(success){last=uri;lastType=new String[]{"image/png","image/jpeg","image/webp"}[format];}
                message.setText(success?t("File saved","Dosya kaydedildi"):t("Could not convert or save this image.","Görsel dönüştürülemedi veya kaydedilemedi."));controls();});
        });
    }
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putParcelable("source",source);}
    @Override public void onBackPressed(){if(!busy)super.onBackPressed();}
    @Override protected void onDestroy(){io.shutdown();super.onDestroy();}
}
