package org.offlineconvert.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.util.Base64;
import android.util.Base64OutputStream;
import java.io.*;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import org.json.JSONException;
import org.json.JSONObject;

final class NativeData {
    private final NativeConverter converter;
    NativeData(NativeConverter converter) { this.converter = converter; }

    static String embedMime(String ext) {
        switch (ext) {
            case "png": return "image/png";
            case "jpg": case "jpeg": return "image/jpeg";
            case "svg": return "image/svg+xml";
            case "gif": return "image/gif";
            case "webp": return "image/webp";
            case "mp3": return "audio/mpeg";
            case "mp4": return "video/mp4";
            case "txt": return "text/plain";
            default: return null;
        }
    }

    private static Reader textReader(File input) throws IOException {
        BufferedInputStream stream = new BufferedInputStream(new FileInputStream(input));
        stream.mark(4);
        int a=stream.read(), b=stream.read(), c=stream.read(), d=stream.read();
        stream.reset();
        String encoding="UTF-8";
        int skip=0;
        if (a==255 && b==254 && c==0 && d==0) { encoding="UTF-32LE"; skip=4; }
        else if (a==0 && b==0 && c==254 && d==255) { encoding="UTF-32BE"; skip=4; }
        else if (a==255 && b==254) { encoding="UTF-16LE"; skip=2; }
        else if (a==254 && b==255) { encoding="UTF-16BE"; skip=2; }
        else if (a==239 && b==187 && c==191) skip=3;
        for (int i=0; i<skip; i++) stream.read();
        return new InputStreamReader(stream, Charset.forName(encoding));
    }

    void encode(File source, File out, String codec) throws IOException {
        Charset charset = Charset.forName(codec.equals("UTF-8-BOM") ? "UTF-8" : codec);
        try (Reader reader=textReader(source); Writer writer=new OutputStreamWriter(new FileOutputStream(out), charset)) {
            if (!codec.equals("UTF-8")) writer.write('\ufeff');
            char[] buffer=new char[8192];
            int n;
            while ((n=reader.read(buffer))!=-1) { converter.check(); writer.write(buffer,0,n); }
        }
    }

    void embed(File source, File out, String mime) throws IOException {
        try (OutputStream output = new BufferedOutputStream(new FileOutputStream(out))) {
            output.write("<!doctype html><meta charset=\"utf-8\">".getBytes(StandardCharsets.UTF_8));
            if (mime.equals("text/plain")) {
                Writer writer = new OutputStreamWriter(output, StandardCharsets.UTF_8);
                writer.write("<pre>");
                try (Reader text=textReader(source)) {
                    char[] buffer=new char[8192];
                    int n;
                    while ((n=text.read(buffer))!=-1) {
                        converter.check();
                        writer.write(new String(buffer,0,n).replace("&","&amp;").replace("<","&lt;").replace(">","&gt;"));
                    }
                }
                writer.write("</pre>");
                writer.flush();
            } else {
                String tag = mime.startsWith("image/") ? "img" : mime.startsWith("audio/") ? "audio" : "video";
                String open = "<"+tag+(tag.equals("img") ? "" : " controls")+" src=\"data:"+mime+";base64,";
                output.write(open.getBytes(StandardCharsets.US_ASCII));
                try (InputStream input=new FileInputStream(source);
                     OutputStream b64=new Base64OutputStream(output,Base64.NO_WRAP | Base64.NO_CLOSE)) {
                    converter.copy(input,b64);
                }
                output.write(("\">"+(tag.equals("img") ? "" : "</"+tag+">")).getBytes(StandardCharsets.US_ASCII));
            }
        }
    }

    void language(File source, File out, boolean toJson) throws IOException {
        try (BufferedReader reader=new BufferedReader(textReader(source));
             Writer writer=Files.newBufferedWriter(out.toPath(), StandardCharsets.UTF_8)) {
            if (toJson) {
                JSONObject result=new JSONObject();
                for (String line; (line=reader.readLine())!=null;) {
                    converter.check();
                    int pos=line.indexOf('=');
                    if (pos>=0 && !line.startsWith("#")) result.put(line.substring(0,pos).trim(),line.substring(pos+1).trim());
                }
                writer.write(result.toString(2));
            } else {
                StringBuilder data=new StringBuilder();
                char[] buffer=new char[8192];
                int n;
                while ((n=reader.read(buffer))!=-1) {converter.check(); data.append(buffer,0,n);}
                JSONObject object=new JSONObject(data.toString());
                Iterator<String> keys=object.keys();
                while (keys.hasNext()) {
                    converter.check();
                    String key=keys.next();
                    writer.write(key+"="+object.get(key)); if (keys.hasNext()) writer.write('\n');
                }
            }
        } catch (JSONException e) { throw new IOException("Invalid language JSON",e); }
    }

    private static String ident(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    List<NativePipeline.Result> exportTables(File source, File dir) throws IOException {
        List<NativePipeline.Result> results=new ArrayList<>();
        try (SQLiteDatabase db=SQLiteDatabase.openDatabase(source.getPath(),null,SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
             Cursor tables=db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND lower(name) NOT GLOB 'sqlite_*' ORDER BY name",null)) {
            while (tables.moveToNext()) {
                converter.check();
                String table=tables.getString(0);
                File out=Files.createTempFile(dir.toPath(),"table-",".csv").toFile();
                try (Cursor rows=db.rawQuery("SELECT * FROM "+ident(table),null);
                     Writer writer=Files.newBufferedWriter(out.toPath(),StandardCharsets.UTF_8)) {
                    csvLine(writer,Arrays.asList(rows.getColumnNames()));
                    while (rows.moveToNext()) {
                        converter.check();
                        List<String> fields=new ArrayList<>();
                        for (int i=0;i<rows.getColumnCount();i++) {
                            if (rows.isNull(i)) fields.add(null);
                            else if (rows.getType(i)==Cursor.FIELD_TYPE_BLOB) fields.add(OciLayer.hex(rows.getBlob(i)));
                            else fields.add(rows.getString(i));
                        }
                        csvLine(writer,fields);
                    }
                }
                results.add(new NativePipeline.Result(out,OutputFile.clean(table)+".csv"));
            }
        }
        if (results.isEmpty()) throw new IOException("Database contains no tables");
        return results;
    }

    private static void csvLine(Writer w,List<String> fields) throws IOException {
        for (int i=0;i<fields.size();i++) {
            if (i!=0) w.write(',');
            String value=fields.get(i);
            if (value == null) continue;
            if (value.isEmpty() || value.indexOf(',')>=0 || value.indexOf('"')>=0 || value.indexOf('\n')>=0 || value.indexOf('\r')>=0)
                w.write("\""+value.replace("\"","\"\"")+"\"");
            else w.write(value);
        }
        w.write('\n');
    }

    // Quoted empty text is a value. An omitted field keeps the SQLite NULL binding.
    private static String csvValue(StringBuilder value, boolean fieldQuoted) {
        return !fieldQuoted && value.length()==0 ? null : value.toString();
    }

    private List<String> readRow(PushbackReader reader) throws IOException {
        List<String> fields=new ArrayList<>();
        StringBuilder value=new StringBuilder();
        boolean quoted=false, fieldQuoted=false, touched=false;
        for (int c; (c=reader.read())!=-1;) {
            converter.check();
            touched=true;
            if (quoted) {
                if (c!='"') value.append((char)c);
                else {
                    int next=reader.read();
                    if (next=='"') value.append('"');
                    else { quoted=false; if (next!=-1) reader.unread(next); }
                }
            } else if (c=='"' && value.length()==0) {
                quoted=true;
                fieldQuoted=true;
            }
            else if (c==',') {
                fields.add(csvValue(value, fieldQuoted));
                fieldQuoted=false;
                value.setLength(0);
            }
            else if (c=='\r' || c=='\n') {
                if (c=='\r') { int next=reader.read(); if (next!='\n' && next!=-1) reader.unread(next); }
                fields.add(csvValue(value, fieldQuoted)); return fields;
            } else value.append((char)c);
        }
        if (quoted) throw new IOException("Unclosed quoted CSV field");
        if (!touched) return null;
        fields.add(csvValue(value, fieldQuoted)); return fields;
    }

    void importCsv(File source, File out, String name) throws IOException {
        String table=ident(name.replaceFirst("(?i)\\.csv$",""));
        try (PushbackReader reader=new PushbackReader(new BufferedReader(textReader(source)));
             SQLiteDatabase db=SQLiteDatabase.openDatabase(out.getPath(),null,SQLiteDatabase.CREATE_IF_NECESSARY | SQLiteDatabase.NO_LOCALIZED_COLLATORS)) {
            List<String> header=readRow(reader);
            if (header==null || header.isEmpty()) throw new IOException("Missing CSV header");
            List<String> first=readRow(reader);
            List<String> columns=new ArrayList<>(), placeholders=new ArrayList<>();
            for (int i=0;i<header.size();i++) {
                String value=first!=null && i<first.size() && first.get(i)!=null ? first.get(i) : "";
                String type="TEXT";
                try { Long.parseLong(value); type="INTEGER"; }
                catch (NumberFormatException notInteger) { try { Double.parseDouble(value); type="REAL"; } catch (NumberFormatException ignored) {} }
                columns.add(ident(Objects.toString(header.get(i), ""))+" "+type); placeholders.add("?");
            }
            db.beginTransaction();
            try {
                db.execSQL("CREATE TABLE "+table+" ("+String.join(",",columns)+")");
                try (SQLiteStatement insert=db.compileStatement("INSERT INTO "+table+" VALUES ("+String.join(",",placeholders)+")")) {
                    for (List<String> row=first;row!=null;row=readRow(reader)) {
                        // A blank record represents NULL in a single-column CSV.
                        // Keep skipping blank lines in multi-column CSV files.
                        if (columns.size()>1 && row.size()==1 && row.get(0)==null) continue;
                        if (row.size()>columns.size()) throw new IOException("CSV row exceeds column count");
                        insert.clearBindings();
                        for (int i=0;i<row.size();i++) if (row.get(i)!=null) insert.bindString(i+1,row.get(i));
                        insert.executeInsert();
                    }
                }
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
        }
    }
}
