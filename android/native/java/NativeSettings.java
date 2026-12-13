package org.offlineconvert.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.json.*;

final class NativeSettings {
    static final NativeSettings DEFAULT = new NativeSettings(0,0,0,0,0);
    final JSONObject perFormat;
    final int width, height, quality, fps, sampleRate;
    NativeSettings(int width,int height,int quality,int fps,int sampleRate) {
        this(width,height,quality,fps,sampleRate,new JSONObject());
    }
    NativeSettings(int width,int height,int quality,int fps,int sampleRate,JSONObject perFormat) {
        this.perFormat=perFormat;
        this.width=width; this.height=height; this.quality=quality; this.fps=fps; this.sampleRate=sampleRate;
    }

    JSONObject siteOptions(NativeFormat format) {
        JSONObject values=perFormat.optJSONObject(format.name());
        return values==null?new JSONObject():values;
    }
    NativeSettings forStep(NativeFormat goal,NativeFormat step,boolean finalStep){
        JSONObject requested=siteOptions(goal);
        if(requested.length()==0 && width==0 && height==0 && quality==0 && fps==0 && sampleRate==0)return this;
        int w=requested.optInt("width",width),h=requested.optInt("height",height);
        int q=finalStep?requested.optInt("quality",quality):quality;
        int rate=requested.optInt("sampleRate",sampleRate),frames=requested.optInt("fps",fps);
        if(!NativeSite.isSite(step))return new NativeSettings(w,h,q,frames,rate,perFormat);
        try{
            JSONObject target=new JSONObject(siteOptions(step).toString()),schema=NativeSite.schema(step);
            String[] keys={"width","height","fps","sampleRate","channels","quality","videoBitrate","audioBitrate","videoCodec","audioCodec","compression"};
            for(int i=0;i<keys.length;i++){
                String key=keys[i];
                if((i>=5 && !finalStep)||!schema.has(key)||target.has(key))continue;
                Object value=requested.opt(key);
                if(value==null){
                    int[] values={w,h,frames,rate,0,q};
                    if(i<values.length&&values[i]>0)value=values[i];
                }
                if(value!=null)target.put(key,value);
            }
            JSONObject all=new JSONObject(perFormat.toString());all.put(step.name(),target);
            return new NativeSettings(w,h,q,frames,rate,all);
        }catch(JSONException e){throw new IllegalStateException(e);}
    }
    NativeSettings withOptions(String json){
        try{return new NativeSettings(width,height,quality,fps,sampleRate,new JSONObject(json));}
        catch(JSONException e){return this;}
    }

    int[] values() { return new int[]{width,height,quality,fps,sampleRate}; }
    static NativeSettings from(int[] data) {
        return data==null || data.length!=5 ? DEFAULT : new NativeSettings(data[0],data[1],data[2],data[3],data[4]);
    }
    static boolean image(NativeFormat f) {return f.image() || "magick".equals(f.engine) || "page-image".equals(f.engine);}
    static boolean video(NativeFormat f) {
        return "stream-av".equals(f.engine) || "stream-video".equals(f.engine) || f.engine==null && f.video();
    }
    static boolean audio(NativeFormat f) {
        return "stream-av".equals(f.engine) || "stream-audio".equals(f.engine) ||
            f.engine==null && (f.mime.startsWith("audio/") || f.video() && f!=NativeFormat.HEVC);
    }

    static void edit(Activity activity, boolean tr, NativeFormat format, NativeSettings current, Consumer<NativeSettings> done) {
        if(NativeSite.isSite(format)){
            SiteOptions.edit(activity,tr,format,current.siteOptions(format),options->{
                try {
                    JSONObject updated=new JSONObject(current.perFormat.toString());updated.put(format.name(),options);
                    done.accept(current.withOptions(updated.toString()));
                }catch(JSONException e){throw new IllegalStateException(e);}
            });
            return;
        }
        NativeUi ui = new NativeUi(activity);
        LinearLayout fields=new LinearLayout(activity);
        fields.setOrientation(LinearLayout.VERTICAL);
        int margin=(int)(20*activity.getResources().getDisplayMetrics().density);
        fields.setPadding(margin,0,margin,0);
        String[] labels=tr ? new String[]{"Genişlik (px)","Yükseklik (px)","Kalite (1–100)","Kare hızı (fps)","Örnekleme hızı (Hz)"}
            : new String[]{"Width (px)","Height (px)","Quality (1–100)","Frame rate (fps)","Sample rate (Hz)"};
        boolean dimensions=image(format)||video(format);
        boolean quality=(format==NativeFormat.JPEG || format==NativeFormat.WEBP || format==NativeFormat.PAGE_WEBP);
        boolean[] show={dimensions,dimensions,quality,video(format),audio(format)};
        int[] maxima={8192,8192,100,240,384000};
        EditText[] inputs=new EditText[5];
        int[] values=current.values();
        for (int i=0;i<labels.length;i++) {
            if (!show[i]) continue;
            TextView label = ui.label(labels[i], 15, ui.text, true);
            ui.add(fields, label, 10);
            EditText input=new EditText(activity);
            input.setId(android.view.View.generateViewId());
            label.setLabelFor(input.getId());
            input.setMinHeight(ui.dp(52));
            input.setInputType(InputType.TYPE_CLASS_NUMBER);
            input.setSingleLine(); input.setHint(tr?"Otomatik":"Auto"); input.setSelectAllOnFocus(true);
            if (values[i]!=0) input.setText(String.valueOf(values[i]));
            inputs[i]=input; fields.addView(input);
        }
        ScrollView scroll=new ScrollView(activity); scroll.addView(fields);
        AlertDialog dialog=new AlertDialog.Builder(activity).setTitle(tr?"Dönüşüm ayarları":"Conversion settings")
            .setView(scroll).setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok,null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            for (int i=0;i<inputs.length;i++) {
                if (inputs[i]==null) continue;
                String text=inputs[i].getText().toString().trim();
                try {
                    values[i]=text.isEmpty()?0:Integer.parseInt(text);
                    if (!text.isEmpty() && (values[i]<1 || values[i]>maxima[i])) throw new NumberFormatException();
                } catch (NumberFormatException bad) {
                    inputs[i].setError("1–"+maxima[i]); return;
                }
            }
            done.accept(from(values).withOptions(current.perFormat.toString())); dialog.dismiss();
        }));
        dialog.show();
    }

    String geometry() {
        return (width>0 ? String.valueOf(width) : "") + "x" + (height>0 ? String.valueOf(height) : "")
            + (width>0 && height>0 ? "!" : "");
    }

    String videoFilter() {
        List<String> filters=new ArrayList<>();
        if (width>0 || height>0) filters.add("scale="+(width>0?width:-2)+":"+(height>0?height:-2));
        if (fps>0) filters.add("fps="+fps);
        filters.add("pad=ceil(iw/2)*2:ceil(ih/2)*2");
        return String.join(",",filters);
    }
}
