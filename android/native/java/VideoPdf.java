package org.offlineconvert.android;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** A single-page PDF containing a local video and its JPEG appearance. */
final class VideoPdf {
    private final RandomAccessFile pdf;
    private final long[] offsets = new long[12];

    private VideoPdf(RandomAccessFile pdf) { this.pdf = pdf; }

    private void text(String text) throws IOException {
        pdf.write(text.getBytes(StandardCharsets.US_ASCII));
    }

    private void begin(int number) throws IOException {
        offsets[number] = pdf.getFilePointer();
        text(number + " 0 obj\n");
    }

    private void object(int number, String dictionary) throws IOException {
        begin(number);
        text("<< " + dictionary + " >>\nendobj\n");
    }

    private void stream(int number, String dictionary, long length) throws IOException {
        begin(number);
        text("<< " + dictionary + " /Length " + length + " >>\nstream\n");
    }

    private void copyStream(int number, String dictionary, File file, Runnable check) throws IOException {
        long remaining = file.length();
        stream(number, dictionary, remaining);
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[65536];
            while (remaining > 0) {
                check.run();
                int count = in.read(buffer, 0, (int)Math.min(buffer.length, remaining));
                if (count < 0) throw new EOFException("Truncated PDF input");
                pdf.write(buffer, 0, count);
                remaining -= count;
            }
            if (in.read() != -1) throw new IOException("PDF input changed during conversion");
        }
        text("\nendstream\nendobj\n");
    }

    private void commandStream(int number, String dictionary, String commands) throws IOException {
        stream(number, dictionary, commands.length());
        text(commands + "\nendstream\nendobj\n");
    }

    private static String filename(String name) {
        StringBuilder hex = new StringBuilder("<FEFF");
        for (byte b : name.getBytes(StandardCharsets.UTF_16BE)) {
            hex.append(Character.forDigit((b & 255) >>> 4, 16));
            hex.append(Character.forDigit(b & 15, 16));
        }
        return hex.append('>').toString();
    }

    static void write(File output, File video, File poster, String name, String format,
            int pixelsWide, int pixelsHigh, Runnable check) throws IOException {
        if ((!format.equals("mp4") && !format.equals("webm")) || video.length() == 0 ||
                poster.length() == 0 || video.length() > 9_000_000_000L ||
                poster.length() > 8_000_000 || pixelsWide <= 0 || pixelsHigh <= 0 ||
                pixelsWide > 8192 || pixelsHigh > 8192 || name.length() > 4096)
            throw new IOException("Invalid video PDF input");
        double scale = 600.0 / Math.max(pixelsWide, pixelsHigh);
        String width = String.format(Locale.ROOT, "%.6f", pixelsWide * scale);
        String height = String.format(Locale.ROOT, "%.6f", pixelsHigh * scale);
        String rect = "[0 0 " + width + " " + height + "]";
        String label = filename(name);
        boolean complete = false;
        try (RandomAccessFile file = new RandomAccessFile(output, "rw")) {
            file.setLength(0);
            VideoPdf w = new VideoPdf(file);
            w.text("%PDF-1.7\n");
            file.write(new byte[]{37, (byte)226, (byte)227, (byte)207, (byte)211, 10});
            w.object(1, "/Type /Catalog /Pages 2 0 R /Extensions << /ADBE << /BaseVersion /1.7 /ExtensionLevel 3 >> >>");
            w.object(2, "/Type /Pages /Count 1 /Kids [3 0 R]");
            w.object(3, "/Type /Page /Parent 2 0 R /MediaBox " + rect +
                    " /Annots [4 0 R] /Resources << /XObject << /Poster 8 0 R >> >> /Contents 10 0 R");
            w.object(4, "/Type /Annot /Subtype /RichMedia /Rect " + rect +
                    " /AP << /N 8 0 R >> /RichMediaContent 5 0 R /RichMediaSettings << " +
                    "/Activation << /Condition /XA /Configuration 11 0 R /Presentation << /Style /Embedded >> >> " +
                    "/Deactivation << /Condition /PI >> >>");
            w.object(5, "/Assets << /Names [" + label + " 6 0 R] >> /Configurations [11 0 R]");
            w.object(6, "/Type /Filespec /F " + label + " /UF " + label + " /EF << /F 7 0 R /UF 7 0 R >>");
            w.copyStream(7, "/Type /EmbeddedFile /Subtype /video#2F" + format +
                    " /Params << /Size " + video.length() + " >>", video, check);
            w.commandStream(8, "/Type /XObject /Subtype /Form /BBox " + rect +
                    " /Resources << /XObject << /Frame 9 0 R >> >>",
                    "q " + width + " 0 0 " + height + " 0 0 cm /Frame Do Q");
            w.copyStream(9, "/Type /XObject /Subtype /Image /Width " + pixelsWide + " /Height " +
                    pixelsHigh + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode", poster, check);
            w.commandStream(10, "", "/Poster Do");
            w.object(11, "/Type /RichMediaConfiguration /Subtype /Video /Instances " +
                    "[<< /Type /RichMediaInstance /Subtype /Video /Asset 6 0 R >>]");
            long xref = file.getFilePointer();
            w.text("xref\n0 12\n0000000000 65535 f \n");
            for (int i = 1; i < w.offsets.length; i++)
                w.text(String.format(Locale.ROOT, "%010d 00000 n \n", w.offsets[i]));
            w.text("trailer\n<< /Size 12 /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
            check.run();
            complete = true;
        } finally {
            if (!complete) java.nio.file.Files.deleteIfExists(output.toPath());
        }
    }
}
