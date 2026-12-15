package org.offlineconvert.android;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.*;
import org.json.JSONObject;

/** BRUH uses little-endian dimensions followed by RGB hex rows. */
final class SiteBruh {
    private static final int MAX_SIDE = 8192;
    private static final long MAX_PIXELS = 16L * 1024 * 1024;
    private static final byte[] HEX = "0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.US_ASCII);

    private SiteBruh() {}

    private static void size(int width, int height) throws IOException {
        if (width < 1 || height < 1 || width > MAX_SIDE || height > MAX_SIDE || (long) width * height > MAX_PIXELS)
            throw new IOException("Unsupported BRUH image size");
    }

    private static int nibble(InputStream input) throws IOException {
        int c;
        do { c = input.read(); } while (c == '\n' || c == '\r');
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        throw new IOException("Invalid or truncated BRUH pixel");
    }

    private static void decode(File source, File output, NativeConverter cv) throws IOException {
        // Limit scanning even when newlines are interleaved between hex digits.
        if (source.length() > 8 + MAX_PIXELS * 8) throw new IOException("BRUH file is too large");
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(source)))) {
            int width = Integer.reverseBytes(in.readInt()), height = Integer.reverseBytes(in.readInt());
            size(width, height);
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            try {
                int[] row = new int[width];
                for (int y = 0; y < height; y++) {
                    cv.check();
                    for (int x = 0; x < width; x++) {
                        int rgb = 0;
                        for (int shift = 20; shift >= 0; shift -= 4) rgb |= nibble(in) << shift;
                        row[x] = 0xff000000 | rgb;
                    }
                    bitmap.setPixels(row, 0, width, 0, y, width, 1);
                }
                try (OutputStream out = new BufferedOutputStream(new FileOutputStream(output))) {
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                        throw new IOException("PNG encoding failed");
                }
            } finally {
                bitmap.recycle();
            }
        }
    }

    private static void encode(File source, File output, NativeConverter cv, JSONObject options) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(source.getPath(), bounds);
        if (!"image/png".equals(bounds.outMimeType)) throw new IOException("Expected a PNG image");
        size(bounds.outWidth, bounds.outHeight);
        int width = options.optInt("width", 0), height = options.optInt("height", 0);
        if (width == 0 && height == 0) {
            width = bounds.outWidth;
            height = bounds.outHeight;
        } else if (height == 0) {
            height = Math.max(1, (int) Math.round((double) width * bounds.outHeight / bounds.outWidth));
        } else if (width == 0) {
            width = Math.max(1, (int) Math.round((double) height * bounds.outWidth / bounds.outHeight));
        }
        size(width, height);
        Bitmap original = BitmapFactory.decodeFile(source.getPath());
        if (original == null) throw new IOException("PNG decoding failed");
        Bitmap bitmap = original;
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(output)))) {
            bitmap = Bitmap.createScaledBitmap(original, width, height, true);
            out.writeInt(Integer.reverseBytes(width));
            out.writeInt(Integer.reverseBytes(height));
            int[] pixels = new int[width];
            byte[] row = new byte[width * 6];
            for (int y = 0; y < height; y++) {
                cv.check();
                bitmap.getPixels(pixels, 0, width, 0, y, width, 1);
                for (int x = 0; x < width; x++)
                    for (int n = 0; n < 6; n++)
                        row[6*x+n] = HEX[(pixels[x] >> (20-4*n)) & 15];
                if (y > 0) out.write('\n');
                out.write(row);
            }
        } finally {
            if (bitmap != original) bitmap.recycle();
            original.recycle();
        }
    }

    static void convert(File input, File output, String from, String to, NativeConverter cv, JSONObject options)
            throws IOException {
        if (from.equals("bruh") && to.equals("png")) decode(input, output, cv);
        else if (from.equals("png") && to.equals("bruh")) encode(input, output, cv, options);
        else throw new IOException("Unsupported BRUH conversion");
    }
}
