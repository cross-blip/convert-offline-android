package org.offlineconvert.android;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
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
    String execute(List<String> command, File input, File output, boolean captureOutput, File work) throws IOException, InterruptedException {
        Process running;
        synchronized (this) {
            check();
            ProcessBuilder builder = new ProcessBuilder(command).directory(work).redirectErrorStream(!captureOutput);
            if(captureOutput)builder.redirectOutput(output);
            for (String key : Arrays.asList("HOME", "TMPDIR", "XDG_CACHE_HOME", "MAGICK_TEMPORARY_PATH")) {
                builder.environment().put(key, work.getPath());
            }
            builder.environment().put("LD_LIBRARY_PATH", context.getApplicationInfo().nativeLibraryDir);
            builder.environment().put("RAYON_NUM_THREADS", "2");
            process = builder.start();
            running = process;
            running.getOutputStream().close();
        }
        StringBuilder log = new StringBuilder();
        try {
            // Drain all diagnostic output while keeping the copy shown in the UI bounded.
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(captureOutput ? running.getErrorStream() : running.getInputStream(), StandardCharsets.UTF_8))) {
                char[] buffer = new char[1024];
                int count;
                while ((count = reader.read(buffer)) != -1) {
                    log.append(buffer, 0, count);
                    if (log.length() > 65536) log.delete(0, log.length() - 65536);
                }
            }
            int status = running.waitFor();
            check();
            if (status != 0) {
                String detail = log.substring(Math.max(0, log.length()-4096)).trim()
                    .replace(input.getAbsolutePath(), "input").replace(output.getAbsolutePath(), "output");
                throw new IOException(detail.isEmpty() ? "Conversion engine exited with code " + status : detail);
            }
            return log.toString();
        } finally {
            synchronized (this) { process = null; }
            if (running.isAlive()) running.destroyForcibly();
        }
    }
}
