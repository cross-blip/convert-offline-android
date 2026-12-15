package org.offlineconvert.android;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

public final class ArchiveRoutesCheck extends Instrumentation {
    @Override public void onCreate(Bundle args) { start(); }

    private List<NativePipeline.Result> run(Context context, Path root, NativeFormat to, String reader,
            String[] names, File... inputs) throws Exception {
        List<Uri> uris = new ArrayList<>();
        for (File file : inputs) uris.add(Uri.fromFile(file));
        NativeConverter converter = new NativeConverter(context);
        return NativeSite.run(context, converter, Files.createTempDirectory(root,"route-").toFile(),
            uris, Arrays.asList(names), reader, to);
    }

    private static byte[] bytes(File file) throws IOException { return Files.readAllBytes(file.toPath()); }

    private static void equal(byte[] actual, byte[] expected) {
        if (!Arrays.equals(actual, expected)) throw new AssertionError("Unexpected output data");
    }

    @Override public void onStart() {
        Bundle status = new Bundle();
        try {
            Context context = getTargetContext();
            Path root = Files.createTempDirectory(context.getFilesDir().toPath(), "archive-test-");
            byte[] content = "abc".getBytes(StandardCharsets.UTF_8);
            File input = Files.write(root.resolve("input"), content).toFile();
            File empty = Files.createFile(root.resolve("empty")).toFile();
            String[] names = {"çıkış/örnek.txt","empty.bin"};
            File zip = run(context, root, NativeFormat.SITE_JSZIP_ZIP, "site:ANY", names, input, empty).get(0).file;
            File tar = run(context, root, NativeFormat.SITE_TAR_TAR, null, new String[]{"a.zip"}, zip).get(0).file;
            File backZip = run(context, root, NativeFormat.SITE_TAR_ZIP, null, new String[]{"a.tar"}, tar).get(0).file;
            try (ZipFile archive = new ZipFile(backZip)) {
                if (archive.getEntry(names[1]).getSize() != 0) throw new AssertionError("Empty entry lost");
                try (InputStream data = archive.getInputStream(archive.getEntry(names[0]))) {
                    ByteArrayOutputStream fetched = new ByteArrayOutputStream();
                    for (int b; (b = data.read()) != -1;) fetched.write(b);
                    equal(fetched.toByteArray(), content);
                }
            }
            List<NativePipeline.Result> extracted = run(context, root, NativeFormat.SITE_JSZIP_ANY, null,
                new String[]{"one.zip","two.zip"}, backZip, backZip);
            Map<String,byte[]> files = new HashMap<>();
            for (NativePipeline.Result result : extracted) files.put(result.name, bytes(result.file));
            if (files.size() != 4) throw new AssertionError("Incomplete ZIP extraction");
            for (String stem : Arrays.asList("one","two")) {
                equal(files.get(stem + "/" + names[0]), content);
                equal(files.get(stem + "/" + names[1]), new byte[0]);
            }
            File gz = run(context, root, NativeFormat.SITE_GZIP_GZ, null, new String[]{"a.tar"}, tar).get(0).file;
            equal(bytes(run(context, root, NativeFormat.SITE_GZIP_TAR, null,
                new String[]{"a.tar.gz"}, gz).get(0).file), bytes(tar));
            File zstd = run(context, root, NativeFormat.SITE_ZSTD_ZST, null, new String[]{"a.tar"}, tar).get(0).file;
            Files.copy(zstd.toPath(), context.getFilesDir().toPath().resolve("candidate.tar.zst"), StandardCopyOption.REPLACE_EXISTING);
            Files.copy(tar.toPath(), context.getFilesDir().toPath().resolve("expected.tar"), StandardCopyOption.REPLACE_EXISTING);
            byte[] svgBytes = "<svg xmlns=\"http://www.w3.org/2000/svg\">  </svg>\n".getBytes(StandardCharsets.UTF_8);
            File svg = Files.write(root.resolve("source.svg"), svgBytes).toFile();
            File svgz = run(context, root, NativeFormat.SITE_SVGZ_SVGZ, null, new String[]{"a.svg"}, svg).get(0).file;
            equal(bytes(run(context, root, NativeFormat.SITE_SVGZ_SVG, null,
                new String[]{"a.svgz"}, svgz).get(0).file), svgBytes);
            File png = root.resolve("source.png").toFile();
            Bitmap bitmap = Bitmap.createBitmap(2, 1, Bitmap.Config.ARGB_8888);
            try (OutputStream out = new FileOutputStream(png)) {
                bitmap.setPixel(0,0,0xffff0000);
                bitmap.setPixel(1,0,0xff0000ff);
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("Fixture failed");
            } finally { bitmap.recycle(); }
            File bruh = run(context, root, NativeFormat.SITE_BRUH_BRUH, null, new String[]{"a.png"}, png).get(0).file;
            equal(bytes(bruh), new byte[]{2,0,0,0,1,0,0,0,'f','f','0','0','0','0','0','0','0','0','f','f'});
            File decoded = run(context, root, NativeFormat.SITE_BRUH_PNG, null, new String[]{"a.bruh"}, bruh).get(0).file;
            bitmap = BitmapFactory.decodeFile(decoded.getPath());
            try {
                if (bitmap.getWidth()!=2 || bitmap.getHeight()!=1 ||
                    bitmap.getPixel(0,0)!=0xffff0000 || bitmap.getPixel(1,0)!=0xff0000ff)
                    throw new AssertionError("BRUH RGB mismatch");
            } finally { bitmap.recycle(); }
            Path jpegXr = root.resolve("fixture.jxr");
            try (InputStream fixture = context.getAssets().open("fixture.jxr")) {
                Files.copy(fixture, jpegXr);
            }
            File jpegXrPng = run(context, root, NativeFormat.SITE_JXR_PNG, null,
                new String[]{"fixture.jxr"}, jpegXr.toFile()).get(0).file;
            bitmap = BitmapFactory.decodeFile(jpegXrPng.getPath());
            try {
                if (bitmap.getWidth()!=2 || bitmap.getHeight()!=2 ||
                    (bitmap.getPixel(0,0) & 0x00ffffff)!=0x00ff0000)
                    throw new AssertionError("JPEG XR pixel mismatch");
            } finally { bitmap.recycle(); }
            status.putString("archives", "passed");
            finish(Activity.RESULT_OK, status);
        } catch (Throwable failure) {
            status.putString("failure", android.util.Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, status);
        }
    }
}
