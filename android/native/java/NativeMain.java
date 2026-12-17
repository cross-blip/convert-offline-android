package org.offlineconvert.android;

import android.app.Activity;
import android.content.ClipData;
import org.offlineconvert.android.nativeapp.R;
import android.content.Intent;
import android.content.Context;
import android.content.res.Configuration;
import android.os.LocaleList;
import android.database.Cursor;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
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
            if (!formats.contains(format)) format = null;
        }
    }

    private static final class Job {
        final Uri uri;
        final NativeFormat format;
        final String name, sourceName, mime, reader;
        final boolean toc, manual, equivalent;
        final NativeSettings settings;
        final List<NativeFormat> path;

        Job(Selection selection, NativeFormat target, boolean advanced) {
            uri = selection.uri;
            settings = selection.settings;
            path = selection.paths.get(target);
            reader = selection.reader;
            toc = selection.toc && supportsToc(target);
            format = target;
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
    private NativeUi ui;
    private LinearLayout content, empty, footer, resultCard, fileHeader, outputActions;
    private ScrollView scroll;
    private Button liveLog;
    private TextView fileHeading, progressLabel, destinationHint, errorHint;
    private Button pick, addMore, more, convertButton, alternate, sharedFormat, cancel, open, share, details;
    private String errorDetails;
    private String lastNotice = "";
    private NativeFormat batchFormat;
    private NativeFormat packFormat = NativeFormat.ARCHIVE_ZIP;
    private ProgressBar progress;
    private boolean advanced;
    private final StringBuilder conversionLog=new StringBuilder();
    private NativeConverter active;
    private List<Job> pending;
    private int pendingRoute;

    private static final String LANGUAGE_PREFS = "language";
    private static final String LANGUAGE_TAG = "tag";
    private static final String[] LANGUAGES = {"", "en", "tr"};

    private static final String THEME_PREFS = "appearance";
    private static final String THEME_KEY = "theme";
    private static final String[] THEMES = {"system", "light", "dark", "oled"};
    private String themeMode;

    static boolean usesOledTheme(Context context) {
        return "oled".equals(context.getSharedPreferences(THEME_PREFS, MODE_PRIVATE).getString(THEME_KEY, "system"));
    }

    @Override protected void attachBaseContext(Context base) {
        themeMode = base.getSharedPreferences(THEME_PREFS, MODE_PRIVATE).getString(THEME_KEY, "system");
        if (Build.VERSION.SDK_INT < 33) {
            String tag = base.getSharedPreferences(LANGUAGE_PREFS, MODE_PRIVATE).getString(LANGUAGE_TAG, "");
            if (!tag.isEmpty()) {
                Configuration config = new Configuration(base.getResources().getConfiguration());
                config.setLocales(LocaleList.forLanguageTags(tag));
                base = base.createConfigurationContext(config);
            }
        }
        if ("light".equals(themeMode) || "dark".equals(themeMode) || "oled".equals(themeMode)) {
            Configuration config = new Configuration(base.getResources().getConfiguration());
            config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | ("light".equals(themeMode) ? Configuration.UI_MODE_NIGHT_NO : Configuration.UI_MODE_NIGHT_YES);
            base = base.createConfigurationContext(config);
        }
        super.attachBaseContext(base);
    }

    private void chooseLanguage() {
        String current = Build.VERSION.SDK_INT >= 33
            ? getSystemService(android.app.LocaleManager.class).getApplicationLocales().toLanguageTags()
            : getSharedPreferences(LANGUAGE_PREFS, MODE_PRIVATE).getString(LANGUAGE_TAG, "");
        String[] labels = {getString(R.string.system_language), "English", "Türkçe"};
        int selectedIndex = Math.max(0, java.util.Arrays.asList(LANGUAGES).indexOf(current));
        new android.app.AlertDialog.Builder(this).setTitle(getString(R.string.app_language))
            .setSingleChoiceItems(labels, selectedIndex, (dialog, index) -> {
                dialog.dismiss();
                String tag = LANGUAGES[index];
                if (tag.equals(current)) return;
                if (Build.VERSION.SDK_INT >= 33) {
                    getSystemService(android.app.LocaleManager.class).setApplicationLocales(LocaleList.forLanguageTags(tag));
                } else {
                    getSharedPreferences(LANGUAGE_PREFS, MODE_PRIVATE).edit().putString(LANGUAGE_TAG, tag).apply();
                    recreate();
                }
            }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private boolean isTurkish() {
        return "tr".equals(getResources().getConfiguration().getLocales().get(0).getLanguage());
    }

    private String t(String en, String tr) { return isTurkish() ? tr : en; }

    private int dp(int size) { return ui.dp(size); }

    @Override public void onCreate(Bundle state) {
        if ("oled".equals(themeMode)) setTheme(R.style.NativeOledTheme);
        super.onCreate(state);
        IO.execute(() -> {
            OutputFile.recover(getApplicationContext());
            File cache = new File(getCacheDir(), "native-conversions");
            File[] previous = cache.listFiles();
            if (previous != null) for (File old : previous) removeTemporary(old);
        });

        ui = new NativeUi(this);
        advanced = getPreferences(MODE_PRIVATE).getBoolean("advanced", false);
        LinearLayout root = ui.column();
        root.setBackgroundColor(ui.background);
        LinearLayout workspace = ui.workspace();
        root.addView(workspace, new LinearLayout.LayoutParams(-1, -1));
        LinearLayout header = ui.row();
        header.setPadding(dp(20), dp(8), dp(12), dp(8));
        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageDrawable(new NativeGlyph(NativeGlyph.Mark.BRAND, android.graphics.Color.WHITE, dp(24)));
        logo.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        logo.setBackground(ui.shape(NativeUi.BLUE, 11, 0));
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams logoSize = new LinearLayout.LayoutParams(dp(36), dp(36));
        logoSize.setMarginEnd(dp(11));
        header.addView(logo, logoSize);
        header.addView(ui.heading("Convert Offline", 20), new LinearLayout.LayoutParams(0, -2, 1));
        more = ui.icon(NativeGlyph.Mark.MORE, t("More options", "Diğer seçenekler"), this::showAppMenu);
        header.addView(more);
        workspace.addView(header);

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        content = ui.column();
        content.setPadding(dp(20), dp(4), dp(20), dp(20));
        scroll.addView(content);
        workspace.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        empty = ui.column();
        empty.setGravity(Gravity.CENTER_HORIZONTAL);
        empty.setPadding(dp(4), 0, dp(4), dp(30));
        ui.add(content, empty, 0);
        empty.addView(new NativeArtwork(this, ui.night), new LinearLayout.LayoutParams(-1, dp(198)));
        TextView lead = ui.heading(t("Convert files", "Dosya dönüştür"), 32);
        lead.setGravity(Gravity.CENTER);
        ui.add(empty, lead, 16);
        TextView hint = ui.label(t("Choose files and an output format.\nEverything stays on your device.",
            "Dosyaları ve çıktı biçimini seç.\nHer şey cihazında kalır."), 16, ui.muted, false);
        hint.setLineSpacing(dp(3), 1);
        hint.setGravity(Gravity.CENTER);
        ui.add(empty, hint, 10);
        pick = ui.action(t("Choose files", "Dosya seç"), true, this::chooseFiles);
        ui.trailing(pick, NativeGlyph.Mark.FOLDER, ui.onAccent);
        ui.add(empty, pick, 30);
        Button paste = ui.action(t("Add from clipboard", "Panodan dosya ekle"), false, this::pasteFiles);
        ui.trailing(paste, NativeGlyph.Mark.COPY, ui.muted);
        ui.add(empty, paste, 12);

        fileHeader = ui.row();
        fileHeading = ui.heading("", 24);
        fileHeader.addView(fileHeading, new LinearLayout.LayoutParams(0, -2, 1));
        addMore = ui.action(t("Add files", "Dosya ekle"), ui.accentSurface, ui.accent, 0, this::chooseFiles);
        ui.leading(addMore, NativeGlyph.Mark.ADD, ui.accent);
        fileHeader.addView(addMore);
        ui.add(content, fileHeader, 18);
        sharedFormat = ui.action(t("Use one format for all", "Tümüne aynı biçimi seç"), false, this::chooseSharedFormat);
        ui.trailing(sharedFormat, NativeGlyph.Mark.DOWN, ui.accent);
        ui.add(content, sharedFormat, 12);
        list = ui.column();
        ui.add(content, list, 0);

        resultCard = ui.card(content, 16);
        status = ui.label("", 18, ui.text, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        resultCard.addView(status);
        errorHint = ui.label(t("Check the file and save location. The log has more details.",
            "Dosyayı ve kayıt konumunu kontrol et. Ayrıntıları günlükte bulabilirsin."), 15, ui.muted, false);
        ui.add(resultCard, errorHint, 8);
        open = ui.action(t("Open file", "Dosyayı aç"), ui.accentSurface, ui.accent, 0, () -> useSaved(false));
        share = ui.action(t("Share", "Paylaş"), false, () -> useSaved(true));
        outputActions = ui.pair(open, share);
        ui.add(resultCard, outputActions, 16);
        details = ui.action(t("Conversion log", "Dönüşüm günlüğü"), ui.surface, ui.accent, 0, this::showDetails);
        ui.add(resultCard, details, 6);

        footer = ui.column();
        footer.setPadding(dp(20), dp(10), dp(20), dp(12));
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ui.accent));
        progressLabel = ui.label("", 15, ui.text, true);
        progressLabel.setMaxLines(2);
        progressLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        progressLabel.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        footer.addView(progressLabel);
        ui.add(footer, progress, 4);
        destinationHint = ui.label(t("Next, choose where to save the result.",
            "Sonraki adımda kayıt konumunu seç."), 14, ui.muted, false);
        destinationHint.setGravity(Gravity.CENTER);
        destinationHint.setPadding(0, 0, 0, dp(10));
        footer.addView(destinationHint);
        convertButton = ui.action(t("Convert", "Dönüştür"), true, this::startConversion);
        ui.trailing(convertButton, NativeGlyph.Mark.ARROW, ui.onAccent);
        ui.add(footer, convertButton, 0);
        alternate = ui.action(t("Batch and archive options", "Toplu işlem ve arşiv"), false, this::showBatchMenu);
        ui.add(footer, alternate, 8);
        cancel = ui.action(t("Cancel conversion", "Dönüşümü iptal et"), false, this::cancel);
        ui.add(footer, cancel, 6);
        liveLog = ui.action(t("Conversion log", "Dönüşüm günlüğü"), ui.background, ui.accent, 0, this::showDetails);
        ui.add(footer, liveLog, 4);
        // On short screens the actions scroll with the files instead of covering them.
        workspace.addView(footer);
        workspace.addOnLayoutChangeListener((v, l, top, r, bottom, ol, ot, or, ob) -> {
            float fontScale = getResources().getConfiguration().fontScale;
            boolean compact = bottom - top < dp(Math.round(460 * fontScale));
            LinearLayout destination = compact ? content : workspace;
            if (footer.getParent() != destination) {
                ((LinearLayout) footer.getParent()).removeView(footer);
                destination.addView(footer);
            }
        });

        getWindow().setStatusBarColor(ui.background);
        getWindow().setNavigationBarColor(ui.background);
        getWindow().getDecorView().setSystemUiVisibility(ui.night ? 0
            : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        if ("oled".equals(themeMode) && Build.VERSION.SDK_INT >= 29) {
            getWindow().setStatusBarContrastEnforced(false);
            getWindow().setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
        }
        setContentView(root);
        root.setOnDragListener((view, event) -> {
            switch (event.getAction()) {
                case android.view.DragEvent.ACTION_DRAG_STARTED:
                    return active == null && pending == null && event.getClipDescription() != null;
                case android.view.DragEvent.ACTION_DROP:
                    if (active != null || pending != null) return false;
                    requestDragAndDropPermissions(event);
                    acceptClips(event.getClipData());
                    render();
                    return true;
                default: return true;
            }
        });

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
            ArrayList<Uri> outputs = state.getParcelableArrayList("outputs");
            ArrayList<String> types = state.getStringArrayList("outputTypes");
            if (outputs != null && types != null && outputs.size() == types.size()) {
                for (int i = 0; i < outputs.size(); i++) saved.add(new Saved(outputs.get(i), types.get(i)));
            }
            errorDetails = state.getString("errors");
            conversionLog.append(state.getString("log", ""));
            if (!saved.isEmpty()) status.setText(savedCount(saved.size()));
            if (errorDetails != null) status.append((saved.isEmpty() ? "" : "\n") + t("Conversion or save failed.", "Dönüşüm veya kayıt tamamlanamadı."));
            String batch=state.getString("batch");
            if(batch!=null)batchFormat=NativeFormat.valueOf(batch);
            String archive = state.getString("archive");
            if (archive != null) packFormat = NativeFormat.valueOf(archive);
            if (state.containsKey("pickerRoute")) {
                pendingRoute = state.getInt("pickerRoute");
                pending = jobs(pendingRoute);
            }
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
        if (pending != null) state.putInt("pickerRoute", pendingRoute);
        ArrayList<Uri> outputs = new ArrayList<>();
        ArrayList<String> types = new ArrayList<>();
        for (Saved output : saved) { outputs.add(output.uri); types.add(output.mime); }
        state.putParcelableArrayList("outputs", outputs);
        state.putStringArrayList("outputTypes", types);
        state.putString("errors", errorDetails);
        state.putString("log", conversionLog.toString());
        state.putBoolean("converting", active != null);
    }

    private void chooseFiles() {
        if (!launch(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK)) renderActions();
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
            LinearLayout card = ui.card(list, 12);
            LinearLayout top = ui.row();
            String extension = NativeFormat.extensionOf(selection.effectiveName()).toUpperCase(java.util.Locale.ROOT);
            TextView badge = ui.fileBadge(extension.isEmpty() || extension.length() > 5
                ? t("FILE", "DOSYA") : extension);
            LinearLayout.LayoutParams badgeSize = new LinearLayout.LayoutParams(-2, -2);
            badgeSize.setMarginEnd(dp(12));
            top.addView(badge, badgeSize);
            TextView name = ui.label(selection.name, 17, ui.text, true);
            name.setMaxLines(2);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            top.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            Button options = ui.icon(NativeGlyph.Mark.MORE,
                t("File options", "Dosya seçenekleri") + " · " + selection.name, () -> showFileMenu(selection));
            options.setEnabled(!busy);
            top.addView(options);
            card.addView(top);

            if (selection.formats.isEmpty()) {
                ui.add(card, ui.label(t("Choose the input format to continue.",
                    "Devam etmek için dosyanın giriş biçimini seç."), 15, ui.muted, false), 10);
                Button identify = ui.action(t("Choose input format", "Giriş biçimini seç"), false, () -> chooseInput(selection));
                identify.setEnabled(!busy);
                ui.add(card, identify, 10);
                continue;
            }
            Button target = ui.action(selection.format == null
                    ? t("Choose output format", "Çıktı biçimini seç")
                    : t("Output", "Çıktı") + " · " + formatName(selection.format),
                ui.accentSurface, ui.accent, 0, () -> chooseOutput(selection));
            ui.trailing(target, NativeGlyph.Mark.DOWN, ui.accent);
            target.setEnabled(!busy);
            target.setContentDescription(selection.format == null ? target.getText()
                : t("Change output format", "Çıktı biçimini değiştir") + " · " + formatName(selection.format));
            ui.add(card, target, 16);
            if (hasSettings(selection.format)) {
                Button settings = ui.action(t("Output settings", "Çıktı ayarları"), ui.surface, ui.muted, 0,
                    () -> editSettings(selection));
                ui.leading(settings, NativeGlyph.Mark.TUNE, ui.muted);
                settings.setEnabled(!busy);
                ui.add(card, settings, 4);
            }
            if (selection.format != null && selection.paths.get(selection.format) == selection.customRoute) {
                ui.add(card, ui.label(routeLabel(selection.customRoute), 14, ui.muted, false), 8);
            }
        }
        renderActions();
    }

    private void chooseTheme() {
        String[] labels = {t("System default", "Sistem varsayılanı"), t("Light", "Açık"),
            t("Dark", "Koyu"), t("OLED Black", "OLED Siyah")};
        int current = Math.max(0, java.util.Arrays.asList(THEMES).indexOf(themeMode));
        new android.app.AlertDialog.Builder(this).setTitle(t("Theme", "Tema"))
            .setSingleChoiceItems(labels, current, (dialog, index) -> {
                dialog.dismiss();
                if (index == current) return;
                getSharedPreferences(THEME_PREFS, MODE_PRIVATE).edit().putString(THEME_KEY, THEMES[index]).apply();
                recreate();
            })
            .setNegativeButton(t("Close", "Kapat"), null).show();
    }

    private void showAppMenu() {
        List<String> titles = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (active == null && pending == null) {
            titles.add(t("Settings", "Ayarlar"));
            actions.add(() -> showMenu(t("Settings", "Ayarlar"), java.util.Collections.singletonList(t("Theme", "Tema")),
                java.util.Collections.singletonList(this::chooseTheme)));
            titles.add(getString(R.string.app_language));
            actions.add(this::chooseLanguage);
            titles.add(t("Add from clipboard", "Panodan dosya ekle"));
            actions.add(this::pasteFiles);
            titles.add(advanced ? t("Hide conversion engines", "Dönüştürme motorlarını gizle")
                : t("Show conversion engines", "Dönüştürme motorlarını göster"));
            actions.add(() -> {
                advanced = !advanced;
                getPreferences(MODE_PRIVATE).edit().putBoolean("advanced", advanced).apply();
                render();
            });
        }
        if (hasDetails()) {
            titles.add(t("Conversion log", "Dönüşüm günlüğü"));
            actions.add(this::showDetails);
        }
        showMenu(t("More options", "Diğer seçenekler"), titles, actions);
    }

    private void pasteFiles() {
        android.content.ClipboardManager clipboard =
            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null || !acceptClips(clipboard.getPrimaryClip())) {
            toast(t("No new files on the clipboard.", "Panoda eklenecek dosya yok."));
        }
        render();
    }

    private void editSettings(Selection selection) {
        NativeSettings.edit(this, isTurkish(), selection.format, selection.settings,
            result -> selection.settings = result);
    }

    private void showFileMenu(Selection selection) {
        List<String> titles = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        titles.add(t("Change input format", "Giriş biçimini değiştir"));
        actions.add(() -> chooseInput(selection));
        String readers = NativeRoutes.readers(NativeFormat.extensionOf(selection.name));
        if (selection.input == null && readers.contains(" ")) {
            titles.add(t("Choose input reader", "Giriş okuyucusunu seç"));
            actions.add(() -> {
                String[] choices = readers.split(" ");
                new android.app.AlertDialog.Builder(this).setTitle(t("Input reader", "Giriş okuyucusu"))
                    .setSingleChoiceItems(choices, java.util.Arrays.asList(choices).indexOf(selection.reader),
                        (dialog, i) -> { selection.reader = choices[i]; dialog.dismiss(); })
                    .setNegativeButton(android.R.string.cancel, null).show();
            });
        }
        if (!selection.formats.isEmpty()) {
            titles.add(t("Choose conversion steps", "Dönüşüm adımlarını seç"));
            actions.add(() -> chooseSteps(selection, new ArrayList<>()));
        }
        if (hasSettings(selection.format)) {
            titles.add(t("Output settings", "Çıktı ayarları"));
            actions.add(() -> editSettings(selection));
        }
        if (supportsToc(selection.format)) {
            titles.add(selection.toc ? t("Turn off table of contents", "İçindekiler tablosunu kapat")
                : t("Include a table of contents", "İçindekiler tablosu ekle"));
            actions.add(() -> selection.toc = !selection.toc);
        }
        if (selection.customRoute != null && selection.paths.get(selection.format) == selection.customRoute) {
            titles.add(t("Use automatic conversion", "Otomatik dönüşüme dön"));
            actions.add(() -> {
                NativeFormat previous = selection.format;
                selection.selectInput(selection.input);
                selection.format = selection.formats.contains(previous) ? previous : null;
                render();
            });
        }
        titles.add(t("Remove file", "Dosyayı çıkar"));
        actions.add(() -> {
            selected.remove(selection);
            releaseUnusedGrants();
            render();
        });
        showMenu(selection.name, titles, actions);
    }

    private void showMenu(String title, List<String> labels, List<Runnable> actions) {
        if (labels.isEmpty()) return;
        LinearLayout panel = ui.column();
        android.widget.ListView menu = new android.widget.ListView(this);
        menu.setDivider(new android.graphics.drawable.ColorDrawable(ui.border));
        menu.setDividerHeight(dp(1));
        menu.setAdapter(ui.rows(labels, false));
        int available = getResources().getConfiguration().screenHeightDp;
        panel.addView(menu, new LinearLayout.LayoutParams(-1, dp(Math.min(labels.size() * 56, available / 2))));
        android.app.Dialog dialog = ui.sheet(title, t("Close", "Kapat"), panel);
        menu.setOnItemClickListener((parent, view, position, id) -> {
            dialog.dismiss();
            actions.get(position).run();
        });
    }

    private String formatName(NativeFormat format) {
        if ("ANY".equals(NativeGraph.family(format))) return t("Extract files", "Dosyaları çıkar");
        if (format == NativeFormat.ORIGINAL_JPEG) return t("Restore original JPEG", "Orijinal JPEG’i geri al");
        if ("csljson".equals(NativeGraph.family(format))) return "CSL JSON";
        return format.extension.toUpperCase(java.util.Locale.ROOT);
    }

    private String outputRow(NativeFormat format) {
        if (format == NativeFormat.ORIGINAL_JPEG) return formatName(format);
        if (advanced) return formatName(format) + "  ·  " + format.label;
        String name = formatName(format);
        String description = format.label.split(" · ", 2)[0];
        return "ANY".equals(NativeGraph.family(format)) || name.equalsIgnoreCase(description)
            ? name : name + "  ·  " + description;
    }

    private void chooseOutput(Selection selection) {
        List<NativeFormat> choices = visibleFormats(selection);
        String input = NativeFormat.extensionOf(selection.effectiveName());
        sortOutputs(choices, input);
        // Stable ordering keeps the familiar formats first within each group.
        String mime = selection.effectiveMime() == null ? "" : selection.effectiveMime();
        String media = mime.startsWith("audio/") ? "audio/" : mime.startsWith("video/") ? "video/"
            : mime.startsWith("image/") ? "image/" : "";
        choices.sort(java.util.Comparator.comparingInt(format -> {
            if (format.extension.equalsIgnoreCase(input)) return 4;
            int category = media.isEmpty() || (format.mime != null && format.mime.startsWith(media)) ? 0 : 2;
            return category + (selection.paths.get(format).size() == 1 ? 0 : 1);
        }));
        searchDialog(t("Output format", "Çıktı biçimi"), choices, this::outputRow, format -> {
            selection.format = format;
            render();
        });
    }

    private void sortOutputs(List<NativeFormat> choices, String input) {
        List<String> common = java.util.Arrays.asList(
            "pdf", "jpg", "png", "webp", "mp4", "mp3", "wav", "docx", "xlsx", "txt", "zip", "svg", "flac", "json", "csv");
        choices.sort(java.util.Comparator.<NativeFormat>comparingInt(format -> {
            if (format.extension.equalsIgnoreCase(input)) return 2;
            return common.contains(format.extension) || "ANY".equals(NativeGraph.family(format)) ? 0 : 1;
        }).thenComparing(this::formatName, String.CASE_INSENSITIVE_ORDER));
    }

    private void chooseSharedFormat() {
        java.util.Map<String,NativeFormat> shared = new java.util.LinkedHashMap<>();
        for (NativeFormat item : visibleFormats(selected.get(0))) shared.putIfAbsent(NativeGraph.family(item), item);
        for (Selection selection : selected) {
            Set<String> supported = new HashSet<>();
            for (NativeFormat format : selection.formats) supported.add(NativeGraph.family(format));
            shared.keySet().retainAll(supported);
        }
        if (shared.isEmpty()) {
            status.setText(t("These files have no common output format.", "Bu dosyaların ortak bir çıktı biçimi yok."));
            renderActions();
            return;
        }
        List<NativeFormat> choices = new ArrayList<>(shared.values());
        sortOutputs(choices, "");
        searchDialog(t("Output format for all files", "Tüm dosyaların çıktı biçimi"), choices,
            this::formatName, choice -> {
                String family = NativeGraph.family(choice);
                for (Selection selection : selected) {
                    for (NativeFormat format : visibleFormats(selection)) {
                        if (family.equals(NativeGraph.family(format))) {
                            selection.format = format;
                            break;
                        }
                    }
                }
                render();
            });
    }

    private List<NativeFormat> visibleFormats(Selection selection){
        if (advanced) return new ArrayList<>(selection.formats);
        return NativeGraph.simpleFormats(selection.effectiveName(),selection.paths);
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
        boolean silent = NativeGraph.imageInput(name, mime);
        for (NativeFormat step : path) silent = NativeGraph.silentOutput(silent, step);
        if(previous!=null){name=previous.outputName(name);mime=previous.mime;}
        List<NativeFormat> available;
        if(previous!=null&&"ANY".equals(NativeGraph.family(previous)))available=new ArrayList<>(java.util.Arrays.asList(NativeFormat.values()));
        else if(previous==null&&selection.input!=null)available=NativeSite.choices(name,mime,selection.input.id);
        else available=new ArrayList<>(new java.util.LinkedHashSet<>(NativeFormat.available(name,mime)));
        if(NativeSite.isSite(previous) && !"ANY".equals(NativeSite.id(previous)))
            available.removeIf(next->NativeSite.isSite(next) && !NativeSite.matches(next,NativeSite.id(previous)) && !NativeSite.wildcardWriter(next));
        if (silent) available.removeIf(next -> !NativeGraph.supportsStreams(true, next));
        formatDialog(t("Next conversion step","Sonraki dönüşüm adımı"),available,step->{
            List<NativeFormat> chosen=new ArrayList<>(path);chosen.add(step);
            android.app.AlertDialog.Builder d=new android.app.AlertDialog.Builder(this).setTitle(routeLabel(chosen));
            d.setPositiveButton(t("Use these steps","Bu adımları kullan"),(v,x)->{setRoute(selection,chosen);render();});
            d.setNegativeButton(t("Add step","Adım ekle"),(v,x)->chooseSteps(selection,chosen));
            if(hasSettings(step))d.setNeutralButton(t("Step settings","Adım ayarları"),(v,x)->
                NativeSettings.edit(this,isTurkish(),step,selection.settings,change->{
                    selection.settings=change;setRoute(selection,chosen);render();
                }));
            d.show();
        });
    }
    private void formatDialog(String title,List<NativeFormat> choices,java.util.function.Consumer<NativeFormat> onSelect) {
        searchDialog(title,choices,f->f.label+"  ·  ."+f.extension,onSelect);
    }
    private <T> void searchDialog(String title,List<T> choices,java.util.function.Function<T,String> display,java.util.function.Consumer<T> onSelect) {
        LinearLayout panel = ui.column();
        LinearLayout search = ui.row();
        search.setBackground(ui.shape(ui.background, 14, ui.border));
        android.widget.EditText input = new android.widget.EditText(this);
        input.setSingleLine();
        input.setSelectAllOnFocus(true);
        input.setHint(t("Search formats (e.g. PDF)", "Biçim ara (ör. PDF)"));
        input.setTextSize(16);
        input.setTextColor(ui.text);
        input.setHintTextColor(ui.muted);
        input.setPadding(dp(14), dp(10), dp(14), dp(10));
        input.setBackground(null);
        input.setMinHeight(dp(54));
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        ui.leading(input, NativeGlyph.Mark.SEARCH, ui.muted);
        search.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        Button clear = ui.icon(NativeGlyph.Mark.CLOSE, t("Clear search", "Aramayı temizle"), () -> input.setText(""));
        search.addView(clear);
        ui.add(panel, search, 0);
        android.widget.ListView results = new android.widget.ListView(this);
        results.setDivider(new android.graphics.drawable.ColorDrawable(ui.border));
        results.setDividerHeight(dp(1));
        int available = getResources().getConfiguration().screenHeightDp;
        LinearLayout.LayoutParams resultSize = new LinearLayout.LayoutParams(-1, dp(Math.min(440, available / 2)));
        resultSize.topMargin = dp(8);
        android.widget.FrameLayout area = new android.widget.FrameLayout(this);
        panel.addView(area, resultSize);
        area.addView(results);
        TextView emptyResults = ui.label(t("No matching format.", "Eşleşen biçim yok."), 15, ui.muted, false);
        emptyResults.setGravity(Gravity.CENTER_HORIZONTAL);
        emptyResults.setPadding(0, dp(22), 0, 0);
        emptyResults.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        area.addView(emptyResults);
        results.setEmptyView(emptyResults);
        List<T> matches = new ArrayList<>();
        ArrayAdapter<String> adapter = ui.rows(new ArrayList<>(), true);
        results.setAdapter(adapter);
        Runnable filter = () -> {
            String query = input.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
            show(clear, input.length() > 0);
            matches.clear();
            adapter.setNotifyOnChange(false);adapter.clear();
            for (T f : choices) {
                String label=display.apply(f);
                String normalized = label.toLowerCase(java.util.Locale.ROOT);
                String term = query.startsWith(".") ? query.substring(1) : query;
                if (normalized.contains(term)) { matches.add(f); adapter.add(label); }
            }
            adapter.notifyDataSetChanged();
            results.setSelection(0);
        };
        input.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            public void onTextChanged(CharSequence text, int start, int before, int count) { filter.run(); }
            public void afterTextChanged(android.text.Editable text) {}
        });
        filter.run();
        android.app.Dialog dialog = ui.sheet(title, t("Close", "Kapat"), panel);
        results.setOnItemClickListener((parent, view, i, id) -> {
            T result=matches.get(i);dialog.dismiss();onSelect.accept(result);
        });
    }

    private static boolean hasSettings(NativeFormat format) {
        if (NativeSite.isSite(format)) return NativeSite.schema(format).length()>0;
        return format != null && (NativeSettings.image(format) || NativeSettings.audio(format) || NativeSettings.video(format));
    }

    private static boolean supportsToc(NativeFormat format) {
        return format != null && "pandoc".equals(format.engine)
            && " html html4 html5 docx odt opendocument epub epub2 epub3 latex context markdown gfm rst asciidoc org typst ms texinfo ".contains(" " + format.muxer + " ");
    }

    private boolean hasDetails() {
        synchronized (conversionLog) {
            return errorDetails != null || conversionLog.length() > 0;
        }
    }

    private void showDetails() {
        TextView text = ui.label("", 14, ui.text, false);
        text.setTextIsSelectable(true);
        synchronized (conversionLog) {
            String log = conversionLog.toString();
            text.setText(errorDetails == null ? log : errorDetails + "\n\n" + log);
        }
        ScrollView pane = new ScrollView(this);
        pane.addView(text);
        LinearLayout body = ui.column();
        Button copy = ui.action(t("Copy log", "Günlüğü kopyala"), true, () -> {
            try {
                android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
                clipboard.setPrimaryClip(ClipData.newPlainText(t("Conversion log", "Dönüşüm günlüğü"),
                    text.getText().toString()));
                if (Build.VERSION.SDK_INT < 33) toast(t("Log copied", "Günlük kopyalandı"));
            } catch (RuntimeException failure) {
                toast(t("Could not copy the log.", "Günlük kopyalanamadı."));
            }
        });
        copy.setEnabled(text.length() > 0);
        ui.leading(copy, NativeGlyph.Mark.COPY, ui.onAccent);
        body.addView(copy);
        text.setTypeface(android.graphics.Typeface.MONOSPACE);
        text.setPadding(dp(12), dp(12), dp(12), dp(12));
        pane.setBackground(ui.shape(ui.background, 12, 0));
        int height = getResources().getConfiguration().screenHeightDp;
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, dp(height / 2));
        size.topMargin = dp(12);
        body.addView(pane, size);
        ui.sheet(t("Conversion log", "Dönüşüm günlüğü"), t("Close", "Kapat"), body);
    }

    private void toast(String message) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show();
    }

    private void renderActions() {
        boolean busy = active != null || pending != null;
        boolean hasFiles = !selected.isEmpty();
        boolean ready = hasFiles && selected.stream().allMatch(file -> file.format != null);
        content.setGravity(hasFiles ? Gravity.TOP : Gravity.CENTER_VERTICAL);
        show(empty, !hasFiles);
        show(fileHeader, hasFiles);
        fileHeading.setText(selected.size() == 1 ? t("1 file", "1 dosya")
            : selected.size() + t(" files", " dosya"));
        pick.setEnabled(!busy);
        addMore.setEnabled(!busy);
        more.setEnabled(!busy || hasDetails());
        show(sharedFormat, selected.size() > 1);
        sharedFormat.setEnabled(!busy);
        show(footer, ready || selected.size() > 1 || active != null);
        show(destinationHint, ready && !busy && status.length() == 0);
        show(convertButton, ready && active == null);
        convertButton.setEnabled(ready && !busy);
        show(alternate, selected.size() > 1 && !busy);
        show(cancel, active != null);
        cancel.setEnabled(active != null && !active.cancelled());
        show(liveLog, active != null);
        liveLog.setEnabled(hasDetails());
        show(progressLabel, active != null);
        show(progress, active != null);
        show(resultCard, active == null && (status.length() > 0 || !saved.isEmpty()));
        if (resultCard.isShown() && !busy && !status.getText().toString().equals(lastNotice)) {
            resultCard.post(() -> scroll.smoothScrollTo(0, resultCard.getTop()));
        }
        lastNotice = status.getText().toString();
        boolean success = !saved.isEmpty() && errorDetails == null && status.getText().toString().equals(savedCount(saved.size()));
        int color = success ? ui.success : errorDetails == null ? ui.text : ui.error;
        convertButton.setText(success ? t("Convert again", "Tekrar dönüştür") : t("Convert", "Dönüştür"));
        status.setTextColor(color);
        ui.leading(status, success ? NativeGlyph.Mark.TICK : NativeGlyph.Mark.ALERT, color);
        show(errorHint, errorDetails != null);
        show(details, hasDetails());
        show(outputActions, !busy && !saved.isEmpty());
        show(open, !busy && saved.size() == 1);
        show(share, !busy && !saved.isEmpty());
    }

    private void show(View view, boolean visible) {
        view.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private boolean outputsMultiple() {
        return selected.size() > 1 ||
            selected.stream().anyMatch(file -> NativeGraph.multiple(file.paths.get(file.format)));
    }

    private void startConversion() {
        if (!outputsMultiple()) {
            chooseDestination(SAVE);
            return;
        }
        showMenu(t("Save results", "Sonuçları kaydet"),
            java.util.Arrays.asList(t("Save to a folder", "Klasöre kaydet"), t("Save as ZIP", "ZIP olarak kaydet")),
            java.util.Arrays.asList(() -> chooseDestination(FOLDER), () -> chooseDestination(ZIP)));
    }

    private void showBatchMenu() {
        showMenu(t("Batch and archive options", "Toplu işlem ve arşiv"),
            java.util.Arrays.asList(t("Convert files together", "Dosyaları birlikte dönüştür"),
                t("Archive original files", "Orijinal dosyaları arşivle")),
            java.util.Arrays.asList(this::chooseTogether, this::chooseArchive));
    }

    private List<Job> jobs(int route) {
        List<Job> jobs = new ArrayList<>();
        for (Selection selection : selected) {
            NativeFormat target = route == BATCH ? batchFormat : route == PACK ? packFormat : selection.format;
            if (target == null) return Collections.emptyList();
            jobs.add(new Job(selection, target, advanced));
        }
        return jobs;
    }

    private void chooseTogether(){
        List<String> names=new ArrayList<>(),mimes=new ArrayList<>();
        for(Selection item:selected){names.add(item.effectiveName());mimes.add(item.effectiveMime());}
        List<NativeFormat> choices=NativeSite.together(names,mimes);
        if (choices.isEmpty()) {
            status.setText(t("These files cannot be converted together.", "Bu dosyalar birleştirilerek dönüştürülemiyor."));
            renderActions();
            return;
        }
        formatDialog(t("Convert selected files together","Seçili dosyaları birlikte dönüştür"),choices,format->{
            batchFormat=format;
            if(hasSettings(format))NativeSettings.edit(this,isTurkish(),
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
        List<Job> plan = jobs(route);
        if (plan.isEmpty() || active != null || pending != null) return;
        Job first = plan.get(0);
        if (route == SAVE && (plan.size() != 1 || NativeGraph.multiple(first.path))) return;
        Intent intent = route == FOLDER ? new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            : new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(route==BATCH?(NativeSite.combined(batchFormat)?batchFormat.mime:"application/zip"):route == PACK ? packFormat.mime : route == ZIP ? "application/zip" : first.format.mime)
                .putExtra(Intent.EXTRA_TITLE, route==BATCH?(NativeSite.combined(batchFormat)?batchFormat.outputName(first.sourceName):"converted.zip"):route == PACK ? "archive." + packFormat.extension : route == ZIP ? "converted.zip" : first.name);
        pending = plan;
        pendingRoute = route;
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
            if (code == pendingRoute) {
                run(plan, target, code);
            }
        }
        render();
    }

    private void cancel() {
        if (active == null) return;
        active.cancel();
        cancel.setEnabled(false);
        progressLabel.setText(t("Cancelling…", "İptal ediliyor…"));
    }

    private void run(List<Job> plan, Uri destination, int route) {
        NativeConverter converter = new NativeConverter(this);
        active = converter;
        saved.clear();
        errorDetails = null;
        synchronized (conversionLog) { conversionLog.setLength(0); }
        status.setText("");
        progressLabel.setText(t("Preparing conversion…", "Dönüşüm hazırlanıyor…"));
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
                progressLabel.setText(t("Converting ", "Dönüştürülüyor ") + (index + 1) + "/" + total + "\n" + job.name);
            }
        });
        File item = Files.createDirectory(directory.toPath().resolve(Integer.toString(index))).toFile();
        try {
            converter.settings = job.settings;
            NativePipeline pipeline=new NativePipeline(this,converter,item);
            if(job.manual){
                recordLog(job.sourceName+" → "+routeLabel(job.path));
                return pipeline.follow(job.uri,job.sourceName,job.mime,job.reader,job.path,job.toc);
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

    private String savedCount(int count) {
        return count + t(count == 1 ? " file saved." : " files saved.", " dosya kaydedildi.");
    }

    private void finishConversion(NativeConverter converter, List<Saved> written, List<String> errors) {
        if (isDestroyed() || active != converter) return;
        active = null;
        saved.addAll(written);
        StringBuilder result = new StringBuilder();
        if (converter.cancelled()) result.append(t("Conversion cancelled.", "Dönüşüm iptal edildi."));
        if (!written.isEmpty()) {
            if (result.length() != 0) result.append('\n');
            result.append(savedCount(written.size()));
        }
        if (!errors.isEmpty() && !converter.cancelled()) {
            if (result.length() != 0) result.append('\n');
            result.append(t("Conversion or save failed.", "Dönüşüm veya kayıt tamamlanamadı."));
            errorDetails = String.join("\n\n", errors);
            if (errorDetails.length() > 12000) errorDetails = errorDetails.substring(0, 12000);
        }
        status.setText(result.toString());
        render();
    }

    private void recordLog(String record) {
        if (record == null) return;
        boolean first;
        synchronized (conversionLog) {
            first = conversionLog.length() == 0;
            conversionLog.append(record).append('\n');
            if (conversionLog.length() > 65000) conversionLog.delete(0, conversionLog.length() - 65000);
        }
        if (first) runOnUiThread(() -> { if (!isDestroyed()) { more.setEnabled(true); liveLog.setEnabled(true); } });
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
            if (sharing) {
                Intent chooser=Intent.createChooser(intent,t("Share converted files","Dönüştürülen dosyaları paylaş"));
                chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,
                    new android.content.ComponentName[]{new android.content.ComponentName(this,NativeMain.class)});
                startActivity(chooser);
            } else startActivity(intent);
        } catch (RuntimeException failure) {
            status.setText(t("No compatible app was available.", "Uygun uygulama bulunamadı."));
        }
    }

    @Override protected void onDestroy() {
        if (active != null) active.cancel();
        super.onDestroy();
    }
}
