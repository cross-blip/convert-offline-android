package org.offlineconvert.android;

import android.content.Context;
import android.util.Base64;
import android.util.Log;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

final class NativePcm {
    private static final int MAX_WAV_BYTES = 65536;

    static {
        System.loadLibrary("convert_pcm");
    }

    private static native int wavToAiff(String input, String output);

    static String convert(Context context, String encoded) throws IOException {
        if (encoded.length() > ((MAX_WAV_BYTES + 2) / 3) * 4) {
            throw new IOException("WAV input exceeds the prototype limit");
        }
        byte[] wav = Base64.decode(encoded, Base64.NO_WRAP);
        validateWav(wav);
        Path folder = Files.createTempDirectory(context.getCacheDir().toPath(), "native-pcm-");
        Path input = folder.resolve("input.wav");
        Path output = folder.resolve("output.aif");
        try {
            Files.write(input, wav);
            long start = System.nanoTime();
            int status = wavToAiff(input.toString(), output.toString());
            if (status != 0) throw new IOException("Native FFmpeg returned " + status);
            long size = Files.size(output);
            if (size < 54 || size > wav.length + 512) throw new IOException("Invalid AIFF size");
            byte[] aiff = Files.readAllBytes(output);
            Log.i("NativeFFmpeg", "PCM WAV to AIFF saved " + aiff.length + " bytes in "
                    + (System.nanoTime() - start) / 1000000.0 + " ms");
            return Base64.encodeToString(aiff, Base64.NO_WRAP);
        } finally {
            Files.deleteIfExists(output);
            Files.deleteIfExists(input);
            Files.deleteIfExists(folder);
        }
    }

    private static void validateWav(byte[] wav) throws IOException {
        if (wav.length <= 44 || wav.length > MAX_WAV_BYTES) throw new IOException("Invalid WAV size");
        ByteBuffer tags = ByteBuffer.wrap(wav);
        ByteBuffer data = tags.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        int channels = data.getShort(22);
        int rate = data.getInt(24);
        int block = data.getShort(32);
        if (tags.getInt(0) != 0x52494646 || tags.getInt(8) != 0x57415645
                || tags.getInt(12) != 0x666d7420 || tags.getInt(36) != 0x64617461
                || data.getInt(4) != wav.length - 8 || data.getInt(16) != 16
                || data.getShort(20) != 1 || data.getShort(34) != 16
                || channels < 1 || channels > 2 || rate < 8000 || rate > 48000
                || block != channels * 2 || data.getInt(28) != rate * block
                || data.getInt(40) != wav.length - 44 || (wav.length - 44) % block != 0) {
            throw new IOException("Expected linear 16-bit PCM WAV");
        }
    }
}
