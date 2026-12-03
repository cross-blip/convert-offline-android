package org.offlineconvert.android;

import android.content.Context;
import android.util.Base64;
import android.util.Log;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

final class NativeHevc {
    private static final java.util.regex.Pattern HEADER = java.util.regex.Pattern.compile(
        "YUV4MPEG2 W([0-9]{1,3}) H([0-9]{1,3}) F([0-9]{1,5}):([0-9]{1,5}) Ip A1:1 C420jpeg");
    private static final byte[] FRAME = "FRAME\n".getBytes(StandardCharsets.US_ASCII);
    private static final int MAX_FRAMES = 12, MAX_INPUT = 256 * 1024, MAX_OUTPUT = 384 * 1024;

    static final class InvalidInput extends IOException {
        InvalidInput(String message) { super(message); }
    }

    static { System.loadLibrary("convert_pcm"); }
    static native boolean hasEncoder();
    private static native int encodeHevc(String pixels, String output, int frames, int width,
                                         int height, int rateNumerator, int rateDenominator);

    static String convert(Context context, String encoded) throws IOException {
        if (encoded.length() > ((MAX_INPUT + 2) / 3) * 4) throw new InvalidInput("Input exceeds 256 KiB");
        final byte[] y4m;
        try {
            y4m = Base64.decode(encoded, Base64.NO_WRAP);
        } catch (IllegalArgumentException invalid) {
            throw new InvalidInput("Invalid encoded input");
        }
        if (y4m.length > MAX_INPUT) throw new InvalidInput("Input exceeds 256 KiB");
        int newline = 0;
        while (newline < 96 && newline < y4m.length && y4m[newline] != '\n') newline++;
        if (newline == 96 || newline == y4m.length) throw new InvalidInput("Missing Y4M header");
        java.util.regex.Matcher header = HEADER.matcher(new String(y4m, 0, newline, StandardCharsets.US_ASCII));
        if (!header.matches()) throw new InvalidInput("Expected progressive square-pixel C420jpeg Y4M");
        int width = Integer.parseInt(header.group(1)), height = Integer.parseInt(header.group(2));
        int num = Integer.parseInt(header.group(3)), den = Integer.parseInt(header.group(4));
        if (width < 64 || width > 320 || height < 64 || height > 320 || (width | height) % 2 != 0
                || width * height > 76800 || den < 1 || num < den || num > 60 * den) {
            throw new InvalidInput("Dimensions or frame rate outside limits");
        }
        int frameBytes = width * height * 3 / 2;
        int stride = FRAME.length + frameBytes;
        int payload = y4m.length - (newline + 1);
        if (payload <= 0 || payload % stride != 0) throw new InvalidInput("Truncated or malformed frame");
        int frames = payload / stride;
        if (frames > MAX_FRAMES || frames * den > 2 * num)
            throw new InvalidInput("Frame count or duration outside limits");
        byte[] pixels = new byte[frames * frameBytes];
        for (int f = 0; f < frames; f++) {
            int start = newline + 1 + f * stride;
            if (!matches(y4m, start, FRAME)) throw new InvalidInput("Invalid frame marker");
            System.arraycopy(y4m, start + FRAME.length, pixels, f * frameBytes, frameBytes);
        }
        Path directory = Files.createTempDirectory(context.getCacheDir().toPath(), "native-hevc-");
        Path input = directory.resolve("input.yuv");
        Path output = directory.resolve("output.hevc");
        try {
            Files.write(input, pixels);
            long start = System.nanoTime();
            int status = encodeHevc(input.toString(), output.toString(), frames, width, height, num, den);
            if (status != 0) throw new IOException("Native HEVC returned " + status);
            long size = Files.size(output);
            if (size <= 0 || size > MAX_OUTPUT) throw new IOException("Invalid HEVC size");
            Log.i("NativeFFmpeg", "libx265 HEVC encoded " + frames + " frames, " + width + "x"
                    + height + " at " + num + "/" + den + ", " + size
                    + " bytes, " + (System.nanoTime() - start) / 1000000.0 + " ms");
            return Base64.encodeToString(Files.readAllBytes(output), Base64.NO_WRAP);
        } finally {
            Files.deleteIfExists(output);
            Files.deleteIfExists(input);
            Files.deleteIfExists(directory);
        }
    }

    private static boolean matches(byte[] data, int offset, byte[] marker) {
        for (int i = 0; i < marker.length; i++) {
            if (data[offset + i] != marker[i]) return false;
        }
        return true;
    }
}
