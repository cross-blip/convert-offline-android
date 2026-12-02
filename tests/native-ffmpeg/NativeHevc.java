package org.offlineconvert.android;

import android.content.Context;
import android.util.Base64;
import android.util.Log;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

final class NativeHevc {
    private static final byte[] HEADER =
        "YUV4MPEG2 W192 H128 F25:1 Ip A1:1 C420jpeg\n".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] FRAME = "FRAME\n".getBytes(StandardCharsets.US_ASCII);
    private static final int FRAME_BYTES = 192 * 128 * 3 / 2;
    private static final int MAX_FRAMES = 4;
    private static final int MAX_INPUT = HEADER.length + MAX_FRAMES * (FRAME.length + FRAME_BYTES);
    private static final int MAX_OUTPUT = 262144;

    static { System.loadLibrary("convert_pcm"); }
    private static native int encodeHevc(String pixels, String output, int frames);

    static String convert(Context context, String encoded) throws IOException {
        if (encoded.length() > ((MAX_INPUT + 2) / 3) * 4) throw new IOException("Input too large");
        byte[] y4m = Base64.decode(encoded, Base64.NO_WRAP);
        int stride = FRAME.length + FRAME_BYTES;
        int payload = y4m.length - HEADER.length;
        if (payload <= 0 || payload % stride != 0 || y4m.length > MAX_INPUT
                || !matches(y4m, 0, HEADER)) throw new IOException("Unsupported Y4M header or size");
        int frames = payload / stride;
        byte[] pixels = new byte[frames * FRAME_BYTES];
        for (int f = 0; f < frames; f++) {
            int start = HEADER.length + f * stride;
            if (!matches(y4m, start, FRAME)) throw new IOException("Invalid frame marker");
            System.arraycopy(y4m, start + FRAME.length, pixels, f * FRAME_BYTES, FRAME_BYTES);
        }
        Path directory = Files.createTempDirectory(context.getCacheDir().toPath(), "native-hevc-");
        Path input = directory.resolve("input.yuv");
        Path output = directory.resolve("output.hevc");
        try {
            Files.write(input, pixels);
            long start = System.nanoTime();
            int status = encodeHevc(input.toString(), output.toString(), frames);
            if (status != 0) throw new IOException("Native HEVC returned " + status);
            long size = Files.size(output);
            if (size <= 0 || size > MAX_OUTPUT) throw new IOException("Invalid HEVC size");
            Log.i("NativeFFmpeg", "libx265 HEVC encoded " + frames + " frames, " + size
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
