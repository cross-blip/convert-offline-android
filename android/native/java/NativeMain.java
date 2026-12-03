package org.offlineconvert.android;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class NativeMain extends Activity {
    private static final int PICK = 1, SAVE = 2, FOLDER = 3, ZIP = 4, PACK = 5, BATCH = 6;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private static final class Selection {
        final Uri uri;
        final String name, mime;
        List<NativeFormat> customRoute, earlierRoute;
        List<NativeFormat> formats;
        java.util.Map<NativeFormat,List<NativeFormat>> paths;
        String reader;
        NativeSite.Input input;
        boolean toc;
        NativeSettings settings = NativeSettings.DEFAULT;
        NativeFormat format;

        Selection(Uri uri, String name, String mime) {
            this.uri = uri;
            this.name = name;
            this.mime = mime;
            selectInput(null);
        }
        String effectiveName(){return input==null?name:input.fileName(name);}
        String effectiveMime(){return input==null?mime:input.mime;}
        void selectInput(NativeSite.Input selected){
            input=selected;
            customRoute=null;earlierRoute=null;
            reader=input==null?NativeRoutes.reader(NativeFormat.extensionOf(name)):"site:"+input.id;
            paths=NativeGraph.paths(effectiveName(),effectiveMime(),input==null?null:input.id,Collections.emptySet());
            formats=new ArrayList<>(paths.keySet());
            format=formats.contains(format)?format:formats.isEmpty()?null:formats.get(0);
        }
    }

    private static final class Job {
        final Uri uri;
        final NativeFormat format;
        final String name, sourceName, mime, reader;
        final boolean toc, manual, equivalent;
        final NativeSettings settings;
        final List<NativeFormat> path;

        Job(Selection selection,boolean advanced) {
            uri = selection.uri;
            settings = selection.settings;
            path = selection.paths.get(selection.format);
            reader = selection.reader;
            toc = selection.toc && supportsToc(selection.format);
            format = selection.format;
            manual=path==selection.customRoute;
            equivalent=!advanced;
            sourceName=selection.effectiveName();mime=selection.effectiveMime();
            name=format.outputName(selection.name);
        }
    }

    private static final class Saved {
        final Uri uri;
        final String mime;
        Saved(Uri uri, String mime) { this.uri = uri; this.mime = mime; }
    }

    private final List<Selection> selected = new ArrayList<>();
    private final List<Saved> saved = new ArrayList<>();
    private LinearLayout list;
    private TextView status;
    private Button pick, save, folder, zip, pack, together, cancel, open, share;
    private NativeFormat batchFormat;
    private NativeFormat packFormat = NativeFormat.ARCHIVE_ZIP;
    private ProgressBar progress;
    private boolean advanced;
    private final StringBuilder conversionLog=new StringBuilder();
    private Button mode,logs,paste;
    private NativeConverter active;
    private List<Job> pending;

    private String t(String en, String tr) {
        return "tr".equals(getResources().getConfiguration().getLocales().get(0).getLanguage()) ? tr : en;
    }

    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }

    private Button button(LinearLayout parent, String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setOnClickListener(v -> action.run());
        parent.addView(button);
        return button;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        IO.execute(() -> {
            OutputFile.recover(getApplicationContext());
            File cache = new File(getCacheDir(), "native-conversions");
            File[] previous = cache.listFiles();
            if (previous != null) for (File old : previous) removeTemporary(old);
        });

        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        content.setPadding(pad, pad, pad, pad);
        scroll.addView(content);
        if (Build.VERSION.SDK_INT >= 35) {
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
        }
        setContentView(scroll);
        advanced=getPreferences(MODE_PRIVATE).getBoolean("advanced",false);
        scroll.setOnDragListener((view,event)->{
            switch(event.getAction()){
                case android.view.DragEvent.ACTION_DRAG_STARTED:return active==null && pending==null && event.getClipDescription()!=null;
                case android.view.DragEvent.ACTION_DROP:
                    if(active!=null||pending!=null)return false;
                    requestDragAndDropPermissions(event);
                    acceptClips(event.getClipData());render();return true;
                default:return true;
            }
        });

        TextView title = new TextView(this);
        title.setText("Convert Offline Native");
        title.setTextSize(24);
        title.setAccessibilityHeading(true);
        content.addView(title);
        pick = button(content, t("Choose files", "Dosya seç"), this::chooseFiles);
        paste=button(content,t("Paste files","Panodan dosya ekle"),()->{
            android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
            if(!acceptClips(clipboard.getPrimaryClip()))status.setText(t("No file on the clipboard.","Panoda dosya yok."));
            render();
        });
        mode=button(content,"",()->{
            advanced=!advanced;getPreferences(MODE_PRIVATE).edit().putBoolean("advanced",advanced).apply();
            for(Selection item:selected)if(!advanced && item.format!=null){
                for(NativeFormat visible:visibleFormats(item))if(NativeGraph.family(visible).equals(NativeGraph.family(item.format))){item.format=visible;break;}
            }
            render();
        });
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        content.addView(list);
        save = button(content, t("Convert and save", "Dönüştür ve kaydet"), () -> chooseDestination(SAVE));
        folder = button(content, t("Save results to a folder", "Sonuçları klasöre kaydet"), () -> chooseDestination(FOLDER));
        zip = button(content, t("Save results as ZIP", "Sonuçları ZIP olarak kaydet"), () -> chooseDestination(ZIP));
        together=button(content,t("Convert selected files together","Seçili dosyaları birlikte dönüştür"),this::chooseTogether);
        pack = button(content, t("Pack original files together", "Dosyaları tek arşivde birleştir"), this::chooseArchive);
        cancel = button(content, t("Cancel conversion", "Dönüşümü iptal et"), this::cancel);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        content.addView(progress);
        status = new TextView(this);
        status.setTextIsSelectable(true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(status);
        logs=button(content,t("Conversion log","Dönüşüm günlüğü"),()->{
            TextView text=new TextView(this);text.setTextIsSelectable(true);text.setPadding(pad,pad,pad,pad);
            synchronized(conversionLog){text.setText(conversionLog.toString());}
            ScrollView pane=new ScrollView(this);pane.addView(text);
            new android.app.AlertDialog.Builder(this).setTitle(t("Conversion log","Dönüşüm günlüğü"))
                .setView(pane).setPositiveButton(android.R.string.ok,null).show();
        });
        open = button(content, t("Open saved file", "Kaydedilen dosyayı aç"), () -> useSaved(false));
        share = button(content, t("Share saved files", "Kaydedilen dosyaları paylaş"), () -> useSaved(true));

        if (state == null) {
            accept(getIntent(), false);
            setIntent(new Intent(this, NativeMain.class));
        } else {
            ArrayList<Uri> uris = state.getParcelableArrayList("inputs");
            ArrayList<String> formats = state.getStringArrayList("formats");
            ArrayList<String> readers = state.getStringArrayList("readers");
            boolean[] tables = state.getBooleanArray("tables");
            for (int i = 0; uris != null && formats != null && i < uris.size(); i++) {
                Selection selection = add(uris.get(i), false);
                if (selection != null) {
                    String forced=state.getString("inputId-"+i);
                    if(forced!=null)selection.selectInput(NativeSite.inputFormats().get(forced));
                    if (readers != null && i < readers.size()) selection.reader = readers.get(i);
                    selection.settings = NativeSettings.from(state.getIntArray("settings-"+i)).withOptions(state.getString("siteOptions-"+i,"{}"));
                    ArrayList<String> custom=state.getStringArrayList("route-"+i);
                    if(custom!=null && !custom.isEmpty()){
                        List<NativeFormat> path=new ArrayList<>();
                        for(String value:custom)path.add(NativeFormat.valueOf(value));
                        setRoute(selection,path);
                    }
                    selection.toc = tables != null && i < tables.length && tables[i];
                    for (NativeFormat format : selection.formats) {
                        if (format.name().equals(formats.get(i))) selection.format = format;
                    }
                }
            }
            String batch=state.getString("batch");
            if(batch!=null)batchFormat=NativeFormat.valueOf(batch);
            String archive = state.getString("archive");
            if (archive != null) packFormat = NativeFormat.valueOf(archive);
            if (state.getBoolean("picker")) pending = jobs();
            if (state.getBoolean("converting")) {
                status.setText(t("Conversion was interrupted. You can start it again.",
                    "Dönüşüm yarıda kaldı. Yeniden başlatabilirsin."));
            }
        }
        if (state == null) releaseUnusedGrants();
        render();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        accept(intent, false);
        render();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        ArrayList<Uri> uris = new ArrayList<>();
        ArrayList<String> formats = new ArrayList<>();
        for (Selection selection : selected) {
            uris.add(selection.uri);
            formats.add(selection.format == null ? "" : selection.format.name());
        }
        state.putParcelableArrayList("inputs", uris);
        state.putStringArrayList("formats", formats);
        ArrayList<String> readers = new ArrayList<>();
        boolean[] tables = new boolean[selected.size()];
        for (int i = 0; i < selected.size(); i++) {
            if(selected.get(i).input!=null)state.putString("inputId-"+i,selected.get(i).input.id);
            state.putIntArray("settings-"+i, selected.get(i).settings.values());
            if(selected.get(i).customRoute!=null){
                ArrayList<String> route=new ArrayList<>();
                for(NativeFormat step:selected.get(i).customRoute)route.add(step.name());
                state.putStringArrayList("route-"+i,route);
            }
            state.putString("siteOptions-"+i, selected.get(i).settings.perFormat.toString());
            readers.add(selected.get(i).reader);
            tables[i] = selected.get(i).toc;
        }
        state.putStringArrayList("readers", readers);
        state.putBooleanArray("tables", tables);
        if(batchFormat!=null)state.putString("batch",batchFormat.name());
        state.putString("archive", packFormat.name());
        state.putBoolean("picker", pending != null);
        state.putBoolean("converting", active != null);
    }

    private void chooseFiles() {
        launch(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK);
    }

    private boolean acceptClips(ClipData clips){
        boolean added=false;
        if(clips!=null)for(int i=0;i<clips.getItemCount();i++)added|=add(clips.getItemAt(i).getUri(),false)!=null;
        return added;
    }

    private void accept(Intent intent, boolean durable) {
        Set<Uri> uris = new LinkedHashSet<>();
        if (intent.getData() != null) uris.add(intent.getData());
        ClipData clips = intent.getClipData();
        if (clips != null) for (int i = 0; i < clips.getItemCount(); i++) {
            uris.add(clips.getItemAt(i).getUri());
        }
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            Object stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (stream instanceof Uri) uris.add((Uri) stream);
        }
        if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
            ArrayList<?> streams = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (streams != null) for (Object stream : streams) {
                if (stream instanceof Uri) uris.add((Uri) stream);
            }
        }
        for (Uri uri : uris) add(uri, durable);
    }

    private Selection add(Uri uri, boolean durable) {
        if (uri == null || !"content".equals(uri.getScheme())) return null;
        for (Selection selection : selected) if (selection.uri.equals(uri)) return null;
        if (durable) try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {}

        String name = t("File", "Dosya");
        String mime = "";
        try (Cursor data = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (data != null && data.moveToFirst() && !data.isNull(0)) name = OutputFile.clean(data.getString(0));
            String type = getContentResolver().getType(uri);
            if (type != null) mime = type;
        } catch (RuntimeException ignored) {}
        Selection selection = new Selection(uri, name, mime);
        selected.add(selection);
        return selection;
    }

    private void releaseUnusedGrants() {
        Set<Uri> keep = new HashSet<>();
        for (Selection file : selected) keep.add(file.uri);
        getContentResolver().getPersistedUriPermissions().forEach(grant -> {
            if (grant.isReadPermission() && !keep.contains(grant.getUri())) try {
                getContentResolver().releasePersistableUriPermission(grant.getUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException ignored) {}
        });
    }

    private void render() {
        list.removeAllViews();
        boolean busy = active != null || pending != null;
        for (Selection selection : selected) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(12), 0, dp(8));
            list.addView(row);

            TextView label = new TextView(this);
            label.setText(selection.name);
            row.addView(label);
            Button inputFormat=button(row,t("Input format","Girdi biçimi")+" · "+
                (selection.input==null?t("Auto","Otomatik"):selection.input.id),()->chooseInput(selection));
            inputFormat.setEnabled(!busy);
            if (selection.format == null) {
                TextView unavailable = new TextView(this);
                unavailable.setText(t("This file type is not supported.", "Bu dosya türü desteklenmiyor."));
                row.addView(unavailable);
            } else {
                String readers = NativeRoutes.readers(NativeFormat.extensionOf(selection.name));
                if (selection.input==null && advanced && readers.contains(" ")) {
                    List<String> choices = java.util.Arrays.asList(readers.split(" "));
                    TextView inputLabel = new TextView(this);
                    inputLabel.setText(t("Input format", "Girdi biçimi"));
                    row.addView(inputLabel);
                    Spinner inputs = new Spinner(this);
                    ArrayAdapter<String> inputAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, choices);
                    inputs.setAdapter(inputAdapter);
                    inputs.setSelection(Math.max(0, choices.indexOf(selection.reader)));
                    inputs.setEnabled(!busy);
                    row.addView(inputs);
                    inputs.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                        public void onItemSelected(android.widget.AdapterView<?> p, View v, int i, long id) {
                            selection.reader = choices.get(i);
                        }
                        public void onNothingSelected(android.widget.AdapterView<?> p) {}
                    });
                }
                android.widget.CheckBox toc = new android.widget.CheckBox(this);
                toc.setText(t("Include a table of contents", "İçindekiler tablosu ekle"));
                toc.setChecked(selection.toc);
                toc.setEnabled(!busy);
                toc.setOnCheckedChangeListener((v, checked) -> selection.toc = checked);
                Spinner formatPicker = new Spinner(this);
                formatPicker.setContentDescription(t("Output format", "Çıktı biçimi") + " · " + selection.name);
                List<NativeFormat> visible=visibleFormats(selection);
                if(!visible.contains(selection.format))for(NativeFormat f:visible){
                    if(NativeGraph.family(f).equals(NativeGraph.family(selection.format))){selection.format=f;break;}
                }
                ArrayAdapter<NativeFormat> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, visible);
                adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                formatPicker.setAdapter(adapter);
                formatPicker.setSelection(visible.indexOf(selection.format));
                formatPicker.setEnabled(!busy);
                row.addView(formatPicker);
                if (visible.size() > 20) {
                    Button search = button(row, t("Search output formats", "Çıktı biçimi ara"),
                        () -> formatDialog(t("Output format","Çıktı biçimi"),visible,f->formatPicker.setSelection(visible.indexOf(f))));
                    search.setEnabled(!busy);
                }
                Button custom=button(row,t("Choose conversion steps","Dönüşüm adımlarını seç"),()->chooseSteps(selection,new ArrayList<>()));
                custom.setEnabled(!busy);
                show(custom,advanced);
                TextView steps=new TextView(this);row.addView(steps);
                List<NativeFormat> existing=selection.paths.get(selection.format);
                if(existing!=null && existing.size()>1)steps.setText(routeLabel(existing));
                Button settings = button(row, t("Conversion settings", "Dönüşüm ayarları"),
                    () -> NativeSettings.edit(this, "tr".equals(getResources().getConfiguration().getLocales().get(0).getLanguage()),
                        selection.format, selection.settings, result -> selection.settings = result));
                settings.setEnabled(!busy);
                show(settings, hasSettings(selection.format));
                row.addView(toc);
                show(toc, supportsToc(selection.format));
                formatPicker.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                    @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                        selection.format = visible.get(position);
                        List<NativeFormat> route=selection.paths.get(selection.format);
                        steps.setText(route!=null&&route.size()>1?routeLabel(route):"");
                        show(toc, supportsToc(selection.format));
                        show(settings, hasSettings(selection.format));
                        renderActions();
                    }
                    @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
                });
            }
            Button remove = button(row, t("Remove file", "Dosyayı çıkar"), () -> {
                selected.remove(selection);
                releaseUnusedGrants();
                render();
            });
            remove.setEnabled(!busy);
        }
        renderActions();
    }

    private List<NativeFormat> visibleFormats(Selection selection){
        if(advanced)return selection.formats;
        java.util.Map<String,NativeFormat> first=new java.util.LinkedHashMap<>();
        for(NativeFormat f:selection.formats){
            String family=NativeGraph.family(f);
            NativeFormat current=first.get(family);
            if(current==null || selection.paths.get(f).size()<selection.paths.get(current).size())first.put(family,f);
        }
        return new ArrayList<>(first.values());
    }

    private void chooseInput(Selection selection){
        java.util.Map<String,NativeSite.Input> all=NativeSite.inputFormats();
        List<String> options=new ArrayList<>();
        String auto=t("Auto","Otomatik");options.add(auto);
        options.addAll(all.keySet());
        searchDialog(t("Input format","Girdi biçimi"),options,key->key.equals(auto)?auto:all.get(key).toString(),
            key->{selection.selectInput(all.get(key));render();});
    }

    private String routeLabel(List<NativeFormat> route){
        List<String> names=new ArrayList<>();
        for(NativeFormat format:route)names.add(format.label);
        return String.join(" → ",names);
    }
    private static void setRoute(Selection selection,List<NativeFormat> path){
        NativeFormat last=path.get(path.size()-1);
        if(selection.customRoute!=null){
            NativeFormat old=selection.customRoute.get(selection.customRoute.size()-1);
            if(selection.earlierRoute!=null)selection.paths.put(old,selection.earlierRoute);
            else{selection.paths.remove(old);selection.formats.remove(old);}
        }
        selection.earlierRoute=selection.paths.get(last);
        selection.customRoute=new ArrayList<>(path);
        selection.paths.put(last,selection.customRoute);
        if(!selection.formats.contains(last))selection.formats.add(last);
        selection.format=last;
    }
    private void chooseSteps(Selection selection,List<NativeFormat> path){
        String name=selection.effectiveName(),mime=selection.effectiveMime();
        NativeFormat previous=path.isEmpty()?null:path.get(path.size()-1);
        if(previous!=null){name=previous.outputName(name);mime=previous.mime;}
        List<NativeFormat> available;
        if(previous!=null&&"ANY".equals(NativeGraph.family(previous)))available=new ArrayList<>(java.util.Arrays.asList(NativeFormat.values()));
        else if(previous==null&&selection.input!=null)available=NativeSite.choices(name,mime,selection.input.id);
        else available=new ArrayList<>(new java.util.LinkedHashSet<>(NativeFormat.available(name,mime)));
        if(NativeSite.isSite(previous) && !"ANY".equals(NativeSite.id(previous)))
            available.removeIf(next->NativeSite.isSite(next) && !NativeSite.matches(next,NativeSite.id(previous)) && !NativeSite.wildcardWriter(next));
        formatDialog(t("Next conversion step","Sonraki dönüşüm adımı"),available,step->{
            List<NativeFormat> chosen=new ArrayList<>(path);chosen.add(step);
            android.app.AlertDialog.Builder d=new android.app.AlertDialog.Builder(this).setTitle(routeLabel(chosen));
            d.setPositiveButton(t("Use these steps","Bu adımları kullan"),(v,x)->{setRoute(selection,chosen);render();});
            d.setNegativeButton(t("Add step","Adım ekle"),(v,x)->chooseSteps(selection,chosen));
            if(hasSettings(step))d.setNeutralButton(t("Step settings","Adım ayarları"),(v,x)->
                NativeSettings.edit(this,"tr".equals(getResources().getConfiguration().getLocales().get(0).getLanguage()),step,selection.settings,change->{
                    selection.settings=change;setRoute(selection,chosen);render();
                }));
            d.show();
        });
    }
    private void formatDialog(String title,List<NativeFormat> choices,java.util.function.Consumer<NativeFormat> onSelect) {
        searchDialog(title,choices,f->f.label+"  ·  ."+f.extension,onSelect);
    }
    private <T> void searchDialog(String title,List<T> choices,java.util.function.Function<T,String> display,java.util.function.Consumer<T> onSelect) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        android.widget.EditText input = new android.widget.EditText(this);
        input.setSingleLine();
        input.setHint(t("Format or extension", "Biçim veya uzantı"));
        panel.addView(input);
        android.widget.ListView results = new android.widget.ListView(this);
        panel.addView(results, new LinearLayout.LayoutParams(-1, dp(300)));
        List<T> matches = new ArrayList<>();
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1,new ArrayList<String>());
        results.setAdapter(adapter);
        Runnable filter = () -> {
            String query = input.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
            matches.clear();
            adapter.setNotifyOnChange(false);adapter.clear();
            for (T f : choices) {
                String label=display.apply(f);
                if (label.toLowerCase(java.util.Locale.ROOT).contains(query)){matches.add(f);adapter.add(label);}
            }
            adapter.notifyDataSetChanged();
        };
        input.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            public void onTextChanged(CharSequence text, int start, int before, int count) { filter.run(); }
            public void afterTextChanged(android.text.Editable text) {}
        });
        filter.run();
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
            .setTitle(title).setView(panel).create();
        results.setOnItemClickListener((parent, view, i, id) -> {
            T result=matches.get(i);dialog.dismiss();onSelect.accept(result);
        });
        dialog.show();
    }

    private static boolean hasSettings(NativeFormat format) {
        if (NativeSite.isSite(format)) return NativeSite.schema(format).length()>0;
        return format != null && (NativeSettings.image(format) || NativeSettings.audio(format) || NativeSettings.video(format));
    }

    private static boolean supportsToc(NativeFormat format) {
        return format != null && "pandoc".equals(format.engine)
            && " html html4 html5 docx odt opendocument epub epub2 epub3 latex context markdown gfm rst asciidoc org typst ms texinfo ".contains(" " + format.muxer + " ");
    }

    private void renderActions() {
        boolean busy = active != null || pending != null;
        boolean ready = !selected.isEmpty() && selected.stream().allMatch(file -> file.format != null);
        boolean multiple = selected.size() > 1 || selected.stream().anyMatch(file -> NativeGraph.multiple(file.paths.get(file.format)));
        pick.setEnabled(!busy);
        paste.setEnabled(!busy);
        mode.setEnabled(!busy);
        mode.setText(advanced?t("Mode · Advanced","Mod · Gelişmiş"):t("Mode · Simple","Mod · Basit"));
        synchronized(conversionLog){show(logs,conversionLog.length()>0);}
        show(save, !multiple);
        save.setEnabled(ready && !busy);
        show(folder, ready);
        show(zip, ready);
        folder.setEnabled(ready && !busy);
        zip.setEnabled(ready && !busy);
        show(together,selected.size()>1);together.setEnabled(ready && !busy);
        show(pack, selected.size() > 1);
        pack.setEnabled(ready && !busy);
        show(cancel, active != null);
        cancel.setEnabled(active != null && !active.cancelled());
        show(progress, active != null);
        show(open, !busy && saved.size() == 1);
        show(share, !busy && !saved.isEmpty());
    }

    private void show(View view, boolean visible) { view.setVisibility(visible ? View.VISIBLE : View.GONE); }

    private List<Job> jobs() {
        List<Job> jobs = new ArrayList<>();
        for (Selection selection : selected) {
            if (selection.format == null) return new ArrayList<>();
            jobs.add(new Job(selection,advanced));
        }
        return jobs;
    }

    private void chooseTogether(){
        List<String> names=new ArrayList<>(),mimes=new ArrayList<>();
        for(Selection item:selected){names.add(item.effectiveName());mimes.add(item.effectiveMime());}
        List<NativeFormat> choices=NativeSite.together(names,mimes);
        if(choices.isEmpty())return;
        formatDialog(t("Convert selected files together","Seçili dosyaları birlikte dönüştür"),choices,format->{
            batchFormat=format;
            if(hasSettings(format))NativeSettings.edit(this,"tr".equals(getResources().getConfiguration().getLocales().get(0).getLanguage()),
                format,selected.get(0).settings,value->{selected.get(0).settings=value;chooseDestination(BATCH);});
            else chooseDestination(BATCH);
        });
    }
    private void chooseArchive() {
        List<NativeFormat> formats = new ArrayList<>();
        List<String> names=new ArrayList<>();
        for(Selection item:selected)names.add(item.name);
        for (NativeFormat f : NativeFormat.values()) if ("archive".equals(f.engine) || NativeSite.packable(f,names)) formats.add(f);
        new android.app.AlertDialog.Builder(this).setTitle(t("Archive format", "Arşiv biçimi"))
            .setItems(formats.stream().map(f -> f.label).toArray(String[]::new), (dialog, index) -> {
                packFormat = formats.get(index);
                chooseDestination(PACK);
            }).show();
    }

    private void chooseDestination(int route) {
        List<Job> plan = jobs();
        if (plan.isEmpty() || active != null || pending != null) return;
        Job first = plan.get(0);
        if (route == SAVE && (plan.size() != 1 || NativeGraph.multiple(first.path))) return;
        Intent intent = route == FOLDER ? new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            : new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(route==BATCH?(NativeSite.combined(batchFormat)?batchFormat.mime:"application/zip"):route == PACK ? packFormat.mime : route == ZIP ? "application/zip" : first.format.mime)
                .putExtra(Intent.EXTRA_TITLE, route==BATCH?(NativeSite.combined(batchFormat)?batchFormat.outputName(first.sourceName):"converted.zip"):route == PACK ? "archive." + packFormat.extension : route == ZIP ? "converted.zip" : first.name);
        pending = plan;
        if (!launch(intent, route)) pending = null;
        render();
    }

    private boolean launch(Intent intent, int code) {
        try {
            startActivityForResult(intent, code);
            return true;
        } catch (RuntimeException unavailable) {
            status.setText(t("The Android file picker could not open.", "Android dosya seçici açılamadı."));
            return false;
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == PICK) {
            if (result == RESULT_OK && data != null) accept(data, true);
            render();
            return;
        }
        List<Job> plan = pending;
        pending = null;
        Uri target = data == null ? null : data.getData();
        if (plan != null && !plan.isEmpty() && result == RESULT_OK
                && target != null && "content".equals(target.getScheme())) {
            if (code == BATCH || code == FOLDER || code == ZIP || code == PACK || code == SAVE && plan.size() == 1 && !NativeGraph.multiple(plan.get(0).path)) {
                run(plan, target, code);
            }
        }
        render();
    }

    private void cancel() {
        if (active == null) return;
        active.cancel();
        cancel.setEnabled(false);
        status.setText(t("Cancelling…", "İptal ediliyor…"));
    }

    private void run(List<Job> plan, Uri destination, int route) {
        NativeConverter converter = new NativeConverter(this);
        active = converter;
        saved.clear();
        synchronized(conversionLog){conversionLog.setLength(0);}
        status.setText(t("Preparing conversion…", "Dönüşüm hazırlanıyor…"));
        IO.execute(() -> {
            List<Saved> written = new ArrayList<>();
            List<String> errors = new ArrayList<>();
            File directory = null;
            try {
                File cache = new File(getCacheDir(), "native-conversions");
                Files.createDirectories(cache.toPath());
                directory = Files.createTempDirectory(cache.toPath(), "job-").toFile();
                if (route==BATCH){
                    List<Uri> uris=new ArrayList<>();List<String> names=new ArrayList<>();
                    for(Job job:plan){uris.add(job.uri);names.add(job.sourceName);}
                    converter.settings=plan.get(0).settings;
                    String forced=plan.get(0).reader;
                    if(forced!=null && !forced.startsWith("site:"))forced=null;
                    for(Job job:plan)if(!java.util.Objects.equals(forced,job.reader)){forced=null;break;}
                    recordLog(names+" → "+batchFormat.label);
                    List<NativePipeline.Result> results=NativeSite.run(this,converter,directory,uris,names,forced,batchFormat);
                    if(NativeSite.combined(batchFormat)){
                        if(results.size()!=1)throw new IOException("Expected one combined file");
                        NativePipeline.Result result=results.get(0);
                        written.add(save(converter,result.file,destination,null,result.name,batchFormat.mime));
                    }else{
                        File archive=new File(directory,"batch.zip");Set<String> used=new HashSet<>();
                        try(ZipOutputStream zs=new ZipOutputStream(new FileOutputStream(archive))){
                            for(NativePipeline.Result result:results){
                                zs.putNextEntry(new ZipEntry(uniqueName(result.name,used)));
                                try(InputStream in=new FileInputStream(result.file)){converter.copy(in,zs);}
                                zs.closeEntry();
                            }
                        }
                        written.add(save(converter,archive,destination,null,"converted.zip","application/zip"));
                    }
                } else if (route==PACK && NativeSite.isSite(packFormat)){
                    List<Uri> uris=new ArrayList<>();List<String> names=new ArrayList<>();
                    Set<String> used=new HashSet<>();
                    for(Job job:plan){uris.add(job.uri);names.add(uniqueName(job.sourceName,used));}
                    converter.settings=plan.get(0).settings;
                    List<NativePipeline.Result> results=NativeSite.run(this,converter,directory,uris,names,"pack:originals",packFormat);
                    if(results.size()!=1)throw new IOException("Expected one archive");
                    written.add(save(converter,results.get(0).file,destination,null,"archive."+packFormat.extension,packFormat.mime));
                } else if (route == PACK) {
                    File archive = new File(directory, "originals.zip");
                    Set<String> names = new HashSet<>();
                    try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(archive))) {
                        for (Job job : plan) {
                            zip.putNextEntry(new ZipEntry(uniqueName(job.sourceName, names)));
                            try (InputStream in = getContentResolver().openInputStream(job.uri)) { converter.copy(in, zip); }
                            zip.closeEntry();
                        }
                    }
                    if (packFormat != NativeFormat.ARCHIVE_ZIP) {
                        File work = Files.createTempDirectory(directory.toPath(), "pack-").toFile();
                        archive = new NativePipeline(this, converter, work).run(Uri.fromFile(archive), "originals.zip",
                            null, packFormat, false).get(0).file;
                    }
                    written.add(save(converter, archive, destination, null, "archive."+packFormat.extension, packFormat.mime));
                } else if (route == ZIP) {
                    File archive = new File(directory, "archive.zip");
                    try (ZipOutputStream output = new ZipOutputStream(new FileOutputStream(archive))) {
                        Set<String> names = new HashSet<>();
                        for (int i = 0; i < plan.size(); i++) {
                            Job job = plan.get(i);
                            for (NativePipeline.Result result : convert(converter, directory, job, i, plan.size())) {
                                output.putNextEntry(new ZipEntry(uniqueName(result.name, names)));
                                try (InputStream input = new FileInputStream(result.file)) {
                                    converter.copy(input, output);
                                }
                                output.closeEntry();
                                result.file.delete();
                            }
                        }
                    }
                    written.add(save(converter, archive, destination, null, "converted.zip", "application/zip"));
                } else {
                    for (int i = 0; i < plan.size(); i++) {
                        Job job = plan.get(i);
                        try {
                            Uri tree = route == FOLDER ? destination : null;
                            List<NativePipeline.Result> results=convert(converter,directory,job,i,plan.size());
                            if(tree==null && results.size()!=1)throw new IOException(t("Choose a folder or ZIP to save all results.","Tüm sonuçları kaydetmek için klasör veya ZIP seç."));
                            for (NativePipeline.Result result : results) {
                                try {
                                    written.add(save(converter,result.file,destination,tree,result.name,"ANY".equals(NativeGraph.family(job.format)) ? OutputFile.mime(result.name) : job.format.mime));
                                } catch (CancellationException stopped) {
                                    throw stopped;
                                } catch (Exception failure) {
                                    errors.add(result.name + "\n" + detail(failure));
                                } finally {
                                    result.file.delete();
                                }
                            }
                        } catch (CancellationException stopped) {
                            throw stopped;
                        } catch (Exception failure) {
                            errors.add(job.name + "\n" + detail(failure));
                        }
                    }
                }
            } catch (CancellationException stopped) {
                // Successful folder writes remain available.
            } catch (Exception failure) {
                errors.add(detail(failure));
            } finally {
                if (directory != null) removeTemporary(directory);
                if (route != FOLDER && written.isEmpty()) removeEmptyDestination(destination);
                runOnUiThread(() -> finishConversion(converter, written, errors));
            }
        });
    }

    private List<NativePipeline.Result> convert(NativeConverter converter, File directory, Job job, int index, int total)
            throws Exception {
        converter.check();
        runOnUiThread(() -> {
            if (!isDestroyed() && active == converter && !converter.cancelled()) {
                status.setText(t("Converting ", "Dönüştürülüyor ") + (index + 1) + "/" + total + "\n" + job.name);
            }
        });
        File item = Files.createDirectory(directory.toPath().resolve(Integer.toString(index))).toFile();
        try {
            converter.settings = job.settings;
            NativePipeline pipeline=new NativePipeline(this,converter,item);
            if(job.manual){
                recordLog(job.sourceName+" → "+routeLabel(job.path));
                return pipeline.follow(job.uri,job.sourceName,job.reader,job.path,job.toc);
            }
            return pipeline.automatic(job.uri,job.sourceName,job.mime,job.reader,job.path,job.toc,job.equivalent,this::recordLog);
        } catch (Exception | OutOfMemoryError error) {
            removeTemporary(item);
            if (error instanceof OutOfMemoryError) throw new IOException("Input too large", error);
            throw error;
        }
    }

    private Saved save(NativeConverter converter, File result, Uri destination, Uri tree, String name, String mime)
            throws Exception {
        converter.check();
        Uri uri = destination;
        if (tree != null) {
            String[] parts = name.split("/");
            Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
            for (int i = 0; i < parts.length - 1; i++) parent = childDirectory(tree, parent, parts[i]);
            name = parts[parts.length - 1];
            uri = DocumentsContract.createDocument(getContentResolver(), parent, mime, name);
            if (uri == null) throw new IOException("Cannot create output file");
        }
        OutputFile out = new OutputFile(this, uri, name, result.length(), tree);
        boolean committed = false;
        try {
            try (InputStream input = new FileInputStream(result)) { converter.copy(input, out.encoderStream()); }
            out.finishEncoded();
            committed = true;
            return new Saved(uri, mime);
        } finally {
            if (!committed) out.abort();
        }
    }

    private Uri childDirectory(Uri tree, Uri parent, String name) throws IOException {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent));
        String[] fields = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, OpenableColumns.DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE};
        try (Cursor items = getContentResolver().query(children, fields, null, null, null)) {
            while (items != null && items.moveToNext()) {
                if (name.equals(items.getString(1)) && DocumentsContract.Document.MIME_TYPE_DIR.equals(items.getString(2))) {
                    return DocumentsContract.buildDocumentUriUsingTree(tree, items.getString(0));
                }
            }
        }
        Uri dir = DocumentsContract.createDocument(getContentResolver(), parent, DocumentsContract.Document.MIME_TYPE_DIR, name);
        if (dir == null) throw new IOException("Cannot create output folder");
        return dir;
    }

    private void removeEmptyDestination(Uri uri) {
        // The system's Create Document picker returns a newly created file.
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0) && cursor.getLong(0) == 0) {
                DocumentsContract.deleteDocument(getContentResolver(), uri);
            }
        } catch (Exception ignored) {}
    }

    private void finishConversion(NativeConverter converter, List<Saved> written, List<String> errors) {
        if (isDestroyed() || active != converter) return;
        active = null;
        saved.addAll(written);
        StringBuilder result = new StringBuilder();
        if (converter.cancelled()) result.append(t("Conversion cancelled.", "Dönüşüm iptal edildi."));
        if (!written.isEmpty()) {
            if (result.length() != 0) result.append('\n');
            result.append(written.size()).append(t(" file(s) saved.", " dosya kaydedildi."));
        }
        if (!errors.isEmpty() && !converter.cancelled()) {
            if (result.length() != 0) result.append('\n');
            result.append(t("Conversion or save failed.", "Dönüşüm veya kayıt tamamlanamadı."));
            for (String error : errors) {
                if (result.length() >= 12000) break;
                result.append("\n\n").append(error);
            }
        }
        status.setText(result.toString());
        render();
    }

    private void recordLog(String record){
        if(record==null)return;
        boolean first;
        synchronized(conversionLog){
            first=conversionLog.length()==0;
            conversionLog.append(record).append('\n');
            if(conversionLog.length()>65000)conversionLog.delete(0,conversionLog.length()-65000);
        }
        if(first)runOnUiThread(()->{if(!isDestroyed())show(logs,true);});
    }
    private String detail(Exception failure) {
        String message = failure.getMessage();
        return message == null ? failure.getClass().getSimpleName() : message;
    }

    private static String uniqueName(String name, Set<String> used) {
        if (used.add(name)) return name;
        int dot = name.lastIndexOf('.');
        if (dot <= name.lastIndexOf('/')) dot = name.length();
        String base = name.substring(0, dot), extension = name.substring(dot);
        for (int number = 2; ; number++) {
            String candidate = base + " (" + number + ")" + extension;
            if (used.add(candidate)) return candidate;
        }
    }

    private static void removeTemporary(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) removeTemporary(child);
        file.delete();
    }

    private void useSaved(boolean sharing) {
        if (saved.isEmpty()) return;
        Saved first = saved.get(0);
        Intent intent;
        if (!sharing) {
            intent = new Intent(Intent.ACTION_VIEW).setDataAndType(first.uri, first.mime);
        } else if (saved.size() == 1) {
            intent = new Intent(Intent.ACTION_SEND).setType(first.mime).putExtra(Intent.EXTRA_STREAM, first.uri);
        } else {
            ArrayList<Uri> uris = new ArrayList<>();
            for (Saved file : saved) uris.add(file.uri);
            intent = new Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        }
        ClipData clips = ClipData.newRawUri("converted", first.uri);
        for (int i = 1; i < saved.size(); i++) clips.addItem(new ClipData.Item(saved.get(i).uri));
        intent.setClipData(clips);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(sharing ? Intent.createChooser(intent, null) : intent);
        } catch (RuntimeException failure) {
            status.setText(t("No compatible app was available.", "Uygun uygulama bulunamadı."));
        }
    }

    @Override protected void onDestroy() {
        if (active != null) active.cancel();
        super.onDestroy();
    }
}
