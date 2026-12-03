package org.offlineconvert.android;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CancellationException;

final class NativeConverter {
    private final Context context;
    NativeSettings settings = NativeSettings.DEFAULT;
    private volatile boolean stopped;
    private Process process;

    NativeConverter(Context context) {
        this.context = context.getApplicationContext();
    }

    synchronized void cancel() {
        stopped = true;
        if (process != null) process.destroyForcibly();
    }

    boolean cancelled() { return stopped; }

    void check() {
        if (stopped) throw new CancellationException();
    }

    void copy(InputStream input, OutputStream output) throws IOException {
        if (input == null) throw new IOException("Cannot open the input file");
        byte[] buffer = new byte[65536];
        int count;
        while ((count = input.read(buffer)) != -1) {
            check();
            output.write(buffer, 0, count);
        }
        check();
    }

    void convert(Uri source, NativeFormat format, File output) throws IOException, InterruptedException {
        convert(source, "", format, output);
    }

    void convert(Uri source, String sourceName, NativeFormat format, File output) throws IOException, InterruptedException {
        check();
        if (format.image()) {
            image(source, format, output);
        } else {
            File input = new File(output.getParentFile(), "source");
            try {
                try (InputStream from = context.getContentResolver().openInputStream(source);
                     OutputStream to = new FileOutputStream(input)) {
                    copy(from, to);
                }
                media(input, sourceName, format, output);
            } finally {
                input.delete();
            }
        }
        check();
        if (output.length() == 0) throw new IOException("Empty conversion output");
    }

    private void image(Uri source, NativeFormat format, File output) throws IOException {
        Bitmap decoded = ImageDecoder.decodeBitmap(
            ImageDecoder.createSource(context.getContentResolver(), source), (decoder, info, actual) -> {
                long pixels = (long) info.getSize().getWidth() * info.getSize().getHeight();
                if (pixels > Runtime.getRuntime().maxMemory() / 12) {
                    throw new IllegalArgumentException("Image too large");
                }
                int srcW = info.getSize().getWidth(), srcH = info.getSize().getHeight();
                if (settings.width > 0 || settings.height > 0) {
                    int w = settings.width > 0 ? settings.width : Math.max(1, Math.round((float)srcW*settings.height/srcH));
                    int h = settings.height > 0 ? settings.height : Math.max(1, Math.round((float)srcH*settings.width/srcW));
                    if ((long)w*h > Runtime.getRuntime().maxMemory()/12) throw new IllegalArgumentException("Image too large");
                    decoder.setTargetSize(w, h);
                }
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
        Bitmap encoded = decoded;
        try {
            Bitmap.CompressFormat codec = Bitmap.CompressFormat.PNG;
            if (format == NativeFormat.JPEG) {
                codec = Bitmap.CompressFormat.JPEG;
                if (decoded.hasAlpha()) {
                    encoded = Bitmap.createBitmap(decoded.getWidth(), decoded.getHeight(), Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(encoded);
                    canvas.drawColor(Color.WHITE);
                    canvas.drawBitmap(decoded, 0, 0, null);
                }
            } else if (format == NativeFormat.WEBP) {
                codec = Build.VERSION.SDK_INT >= 30 ? Bitmap.CompressFormat.WEBP_LOSSY : Bitmap.CompressFormat.WEBP;
            }
            check();
            try (OutputStream out = new FileOutputStream(output)) {
                if (!encoded.compress(codec, settings.quality > 0 ? settings.quality : 90, out)) throw new IOException("Image encoding failed");
            }
        } finally {
            if (encoded != decoded) encoded.recycle();
            decoded.recycle();
        }
    }

    List<File> convertDocument(Uri source, String name, NativeFormat format, File directory)
            throws IOException, InterruptedException {
        check();
        String ext = NativeFormat.extensionOf(name);
        // Only the sanitized extension reaches the native input path.
        if (!ext.matches("[a-z0-9]{1,12}")) ext = "pdf";
        if ("pclm".equals(ext)) ext = "pdf";
        File input = new File(directory, "source." + ext);
        try {
            try (InputStream from = context.getContentResolver().openInputStream(source);
                 OutputStream to = new FileOutputStream(input)) {
                copy(from, to);
            }
            File binary = new File(context.getApplicationInfo().nativeLibraryDir, "libconvert_mupdf.so");
            String pattern = format.pages ? "page-%08d." : "result.";
            File destination = new File(directory, pattern + format.extension);
            List<String> command = new ArrayList<>(Arrays.asList(
                binary.getAbsolutePath(), "convert", "-F", format.muxer, "-o", destination.getAbsolutePath()));
            if (format == NativeFormat.DOCUMENT_SVG) command.addAll(Arrays.asList("-O", "text=text"));
            command.add(input.getAbsolutePath());
            execute(command, input, destination);
            File[] files = directory.listFiles((dir, candidate) ->
                candidate.endsWith("." + format.extension)
                    && (format.pages ? candidate.startsWith("page-") : candidate.equals(destination.getName())));
            if (files == null || files.length == 0) throw new IOException("Empty conversion output");
            Arrays.sort(files, Comparator.comparing(File::getName));
            for (File file : files) {
                check();
                if (!file.isFile() || file.length() == 0) throw new IOException("Empty conversion output");
            }
            return Arrays.asList(files);
        } finally {
            input.delete();
        }
    }

    private void media(File input, String name, NativeFormat format, File output) throws IOException, InterruptedException {
        File binary = new File(context.getApplicationInfo().nativeLibraryDir, "libconvert_ffmpeg.so");
        List<String> command = new ArrayList<>(Arrays.asList(
            binary.getAbsolutePath(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y",
            "-protocol_whitelist", "file", "-threads", "2"));
        String demuxer = NativeMedia.demuxer(NativeFormat.extensionOf(name));
        if (demuxer != null) command.addAll(Arrays.asList("-f", demuxer));
        command.addAll(Arrays.asList("-i", input.getAbsolutePath(),
            "-map_metadata", "-1", "-map_chapters", "-1", "-sn", "-dn"));
        if (format.engine != null && format.engine.startsWith("stream-")) {
            if (format.engine.equals("stream-audio")) command.addAll(Arrays.asList("-map", "0:a:0", "-vn"));
            else {
                command.addAll(Arrays.asList("-map", "0:V:0", "-vf", settings.videoFilter()));
                if (format.engine.equals("stream-av")) command.addAll(Arrays.asList("-map", "0:a:0?"));
                else command.add("-an");
            }
        } else if (format.video()) {
            command.addAll(Arrays.asList("-map", "0:V:0", "-vf", settings.videoFilter(),
                "-pix_fmt", "yuv420p"));
            if (format == NativeFormat.HEVC) command.add("-an");
            else command.addAll(Arrays.asList("-map", "0:a:0?"));
        } else {
            command.addAll(Arrays.asList("-map", "0:a:0", "-vn"));
        }
        command.addAll(Arrays.asList(format.options));
        if (NativeSettings.audio(format) && settings.sampleRate > 0)
            command.addAll(Arrays.asList("-ar", String.valueOf(settings.sampleRate)));
        command.addAll(Arrays.asList("-threads", "2", "-f", format.muxer, output.getAbsolutePath()));

        execute(command, input, output);
    }

    void execute(List<String> command, File input, File output) throws IOException, InterruptedException {
        execute(command,input,output,false);
    }

    String execute(List<String> command, File input, File output, boolean captureOutput) throws IOException, InterruptedException {
        return execute(command,input,output,captureOutput,output.getParentFile());
    }
    private static void link(File name, File target) throws IOException {
        java.nio.file.Path path = name.toPath();
        if (java.nio.file.Files.isSymbolicLink(path) && java.nio.file.Files.readSymbolicLink(path).equals(target.toPath())) return;
        java.nio.file.Files.createSymbolicLink(path, target.toPath());
    }

    String execute(List<String> command, File input, File output, boolean captureOutput, File work) throws IOException, InterruptedException {
        File libraries = new File(context.getApplicationInfo().nativeLibraryDir);
        String libraryPath = libraries.getPath();
        File loader = new File(libraries, "libpandoc_ld-linux-armhf_so_3.so");
        boolean armPandoc = new File(command.get(0)).getName().equals("libconvert_pandoc.so") && loader.isFile();
        if (armPandoc) {
            work = new File(work, "pandoc-runtime");
            File data = new File(work, "data");
            java.nio.file.Files.createDirectories(data.toPath());
            link(new File(work, ".p-ld"), loader);
            link(new File(data, "data"), SiteTools.data(context, this, "pandoc-armhf-data"));
            String[] names = {"ld-linux-armhf.so.3", "libc.so.6", "libm.so.6", "libffi.so.8", "libgmp.so.10",
                "liblua5.4.so.0", "libnuma.so.1", "libyaml-0.so.2", "libgcc_s.so.1", "libz.so.1"};
            for (String name : names) {
                link(new File(work, name), new File(libraries, "libpandoc_" + name.replace('.', '_') + ".so"));
            }
            libraryPath = work.getPath();
            // PandocPure imports only explicitly supplied paths into its sandbox.
            // Supply the packaged reference files through an option unused by the chosen writer.
            boolean epub = false;
            for (int i = 1; i < command.size(); i++) {
                if (("--to".equals(command.get(i - 1)) || "-t".equals(command.get(i - 1))) &&
                    command.get(i).startsWith("epub")) epub = true;
            }
            command = new ArrayList<>(command);
            command.add(epub ? "--reference-doc=data/data" : "--epub-embed-font=data/data");
            command.add("--data-dir=data/data");
        }
        File diagnostics = File.createTempFile("engine-", ".log", work);
        Process running = null;
        try {
            synchronized (this) {
                check();
                ProcessBuilder builder = new ProcessBuilder(command).directory(work);
                if (captureOutput) {
                    builder.redirectOutput(output);
                    builder.redirectError(diagnostics);
                } else {
                    builder.redirectErrorStream(true);
                    builder.redirectOutput(diagnostics);
                }
                for (String key : Arrays.asList("HOME", "TMPDIR", "XDG_CACHE_HOME", "MAGICK_TEMPORARY_PATH")) {
                    builder.environment().put(key, work.getPath());
                }
                builder.environment().put("LD_LIBRARY_PATH", libraryPath);
                if (armPandoc) builder.environment().put("pandoc_datadir", new File(work, "data").getPath());
                builder.environment().put("RAYON_NUM_THREADS", "2");
                running = builder.start();
                process = running;
                running.getOutputStream().close();
            }
            int status = running.waitFor();
            check();
            String log;
            // Android can close a process pipe while a reader is draining it.
            try (RandomAccessFile file = new RandomAccessFile(diagnostics, "r")) {
                byte[] tail = new byte[(int) Math.min(file.length(), status == 0 ? 65536 : 4096)];
                file.seek(file.length() - tail.length);
                file.readFully(tail);
                log = new String(tail, StandardCharsets.UTF_8);
            }
            if (status != 0) {
                String detail = log.trim().replace(input.getAbsolutePath(), "input").replace(output.getAbsolutePath(), "output");
                throw new IOException(detail.isEmpty() ? "Conversion engine exited with code " + status : detail);
            }
            return log;
        } finally {
            synchronized (this) {
                if (process == running) process = null;
            }
            if (running != null && running.isAlive()) running.destroyForcibly();
            diagnostics.delete();
        }
    }
}
