package org.offlineconvert.android;

import android.app.*;
import android.text.InputType;
import android.widget.*;
import java.util.*;
import java.util.function.Consumer;
import org.json.*;

final class SiteOptions {
    private SiteOptions(){}
    static void edit(Activity a,boolean tr,NativeFormat format,JSONObject current,Consumer<JSONObject> finish){
        JSONObject schema=NativeSite.schema(format);
        NativeUi ui = new NativeUi(a);
        LinearLayout form=new LinearLayout(a);
        form.setOrientation(LinearLayout.VERTICAL);
        int padding=Math.round(20*a.getResources().getDisplayMetrics().density);
        form.setPadding(padding,0,padding,padding);
        Map<String,android.view.View> fields=new LinkedHashMap<>();
        Map<String,JSONObject> specs=new LinkedHashMap<>();
        for(Iterator<String> it=schema.keys();it.hasNext();){
            String key=it.next();JSONObject spec=schema.optJSONObject(key);
            if(spec==null)spec=new JSONObject();
            specs.put(key,spec);
            TextView label = ui.label(spec.optString("label",key)+
                (spec.has("unit")?" ("+spec.optString("unit")+")":""), 15, ui.text, true);
            ui.add(form, label, 10);
            JSONArray choices=spec.optJSONArray("values");
            if(choices!=null){
                List<String> labels=new ArrayList<>();labels.add(tr?"Otomatik":"Auto");
                for(int i=0;i<choices.length();i++)labels.add(choices.optString(i));
                Spinner spinner=new Spinner(a);spinner.setAdapter(new ArrayAdapter<>(a,android.R.layout.simple_spinner_dropdown_item,labels));
                spinner.setSelection(Math.max(0,labels.indexOf(current.optString(key))));fields.put(key,spinner);form.addView(spinner);
            }else if(spec.optString("type").equals("boolean")){
                CheckBox check=new CheckBox(a);check.setChecked(current.optBoolean(key));fields.put(key,check);form.addView(check);
            }else{
                EditText edit=new EditText(a);edit.setSingleLine();edit.setSelectAllOnFocus(true);
                edit.setHint(tr?"Otomatik":"Auto");
                if(isNumeric(key,spec))edit.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL|InputType.TYPE_NUMBER_FLAG_SIGNED);
                edit.setText(current.optString(key,""));fields.put(key,edit);form.addView(edit);
            }
            android.view.View field = fields.get(key);
            field.setId(android.view.View.generateViewId());
            label.setLabelFor(field.getId());
            field.setMinimumHeight(ui.dp(52));
        }
        ScrollView scroll=new ScrollView(a);scroll.addView(form);
        AlertDialog d=new AlertDialog.Builder(a).setTitle(format.label).setView(scroll).setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(android.R.string.ok,null).create();
        d.setOnShowListener(x->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            JSONObject result=new JSONObject();
            for(String key:fields.keySet()){
                android.view.View field=fields.get(key);JSONObject spec=specs.get(key);
                try{
                    if(field instanceof Spinner){
                        Spinner s=(Spinner)field;if(s.getSelectedItemPosition()>0)result.put(key,s.getSelectedItem().toString());
                    }else if(field instanceof CheckBox){result.put(key,((CheckBox)field).isChecked());}
                    else{
                        EditText edit=(EditText)field;String value=edit.getText().toString().trim();
                        if(value.isEmpty())continue;
                        if(isNumeric(key,spec)){
                            double valueN=Double.parseDouble(value);
                            double min=spec.optDouble("min",minimum(key)),max=spec.optDouble("max",maximum(key));
                            boolean whole=spec.optBoolean("integer",Arrays.asList("width","height","quality","compression","sampleRate","channels","audioBitrate","videoBitrate").contains(key));
                            if(!Double.isFinite(valueN)||valueN<min||valueN>max||whole&&valueN!=Math.rint(valueN))
                                throw new NumberFormatException();
                            result.put(key,valueN);
                        }else{
                            if(value.length()>spec.optInt("maxLength",Integer.MAX_VALUE)
                                    || spec.has("pattern")&&!value.matches(spec.getString("pattern")))throw new NumberFormatException();
                            result.put(key,value);
                        }
                    }
                }catch(JSONException|NumberFormatException invalid){
                    if(field instanceof EditText)((EditText)field).setError(tr?"Geçerli bir değer gir":"Enter a valid value");return;
                }
            }
            finish.accept(result);d.dismiss();
        }));d.show();
    }
    private static boolean isNumeric(String key,JSONObject s){return s.optString("type").equals("number")||
        Arrays.asList("width","height","quality","compression","sampleRate","fps","fontSize","scale","channels","margin","audioBitrate","videoBitrate").contains(key);}
    private static double minimum(String key){return key.equals("compression")?0:key.equals("sampleRate")?1000:1;}
    private static double maximum(String key){
        switch(key){
            case "compression":return 9; case "quality":return 100; case "channels":return 8;
            case "fps":return 240; case "sampleRate":return 384000; default:return Integer.MAX_VALUE;
        }
    }
}
