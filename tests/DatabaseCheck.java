package org.offlineconvert.android;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Bundle;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** Runs against the actual Android SQLite implementation and native job pipeline. */
public final class DatabaseCheck extends Instrumentation {
    @Override public void onCreate(Bundle args) { start(); }

    @Override public void onStart() {
        Bundle status = new Bundle();
        try {
            Context context = getTargetContext();
            File dir = Files.createTempDirectory(context.getCacheDir().toPath(), "db-test").toFile();
            File source = new File(dir, "source.db");
            // Match the converter's SQLite flags so Android does not add android_metadata.
            try (SQLiteDatabase db = SQLiteDatabase.openDatabase(source.getPath(), null,
                    SQLiteDatabase.CREATE_IF_NECESSARY | SQLiteDatabase.NO_LOCALIZED_COLLATORS)) {
                db.execSQL("CREATE TABLE SQLiteX (a TEXT, b TEXT)");
                db.execSQL("INSERT INTO SQLiteX VALUES ('',NULL),('one,two','ü')");
                db.execSQL("CREATE TABLE ordinary (id INTEGER PRIMARY KEY AUTOINCREMENT)");
            }
            NativeConverter converter = new NativeConverter(context);
            NativePipeline pipeline = new NativePipeline(context, converter, dir);
            List<NativePipeline.Result> tables = pipeline.run(Uri.fromFile(source), source.getName(), null, NativeFormat.DATA_CSV, false);
            if (tables.size() != 2) throw new AssertionError("Expected two user tables, got " + tables.size());
            NativePipeline.Result csv = tables.get(0);
            if (!csv.name.equals("SQLiteX.csv")) throw new AssertionError(csv.name);
            String text = new String(Files.readAllBytes(csv.file.toPath()), StandardCharsets.UTF_8);
            if (!text.equals("a,b\n\"\",\n\"one,two\",ü\n")) throw new AssertionError(text);
            File restore = new File(dir, "restore.db");
            new NativeData(converter).importCsv(csv.file, restore, csv.name);
            try (SQLiteDatabase db = SQLiteDatabase.openDatabase(restore.getPath(), null, SQLiteDatabase.OPEN_READONLY);
                 Cursor rows = db.rawQuery("SELECT a,b FROM SQLiteX ORDER BY rowid", null)) {
                if (!rows.moveToFirst() || !"".equals(rows.getString(0)) || !rows.isNull(1)
                        || !rows.moveToNext() || !"one,two".equals(rows.getString(0)) || !"ü".equals(rows.getString(1)))
                    throw new AssertionError("SQLite text / NULL round trip");
            }
            status.putString("database", "passed");
            finish(Activity.RESULT_OK, status);
        } catch (Throwable failure) {
            status.putString("failure", android.util.Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, status);
        }
    }
}
