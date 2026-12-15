package org.offlineconvert.android;

import java.io.*;
import java.util.zip.*;

/** Streaming gzip and ZIP operations for the native archive routes. */
final class ArchiveStreams {
    private static final long MAX_OUTPUT = 512L * 1024 * 1024;
    static final int MAX_ENTRIES = 10000;

    private ArchiveStreams() {}

    static final class Budget {
        long remaining = MAX_OUTPUT;
        long copy(InputStream in, OutputStream out, Runnable check, CRC32 crc) throws IOException {
            byte[] buffer = new byte[65536];
            long total = 0;
            for (int count; (count = in.read(buffer)) != -1;) {
                check.run();
                remaining -= count;
                if (remaining < 0) throw new IOException("Archive exceeds 512 MiB output limit");
                if (crc != null) crc.update(buffer, 0, count);
                out.write(buffer, 0, count);
                total += count;
            }
            return total;
        }
    }

    private static final class LevelGzip extends GZIPOutputStream {
        LevelGzip(OutputStream output, int level) throws IOException {
            super(output);
            def.setLevel(level);
        }
    }

    static void gzip(File source, File target, boolean encode, boolean svg, int level, Runnable check)
            throws IOException {
        try (BufferedInputStream input = new BufferedInputStream(new FileInputStream(source));
             OutputStream output = new BufferedOutputStream(new FileOutputStream(target))) {
            input.mark(2);
            boolean compressed = input.read() == 0x1f && input.read() == 0x8b;
            input.reset();
            // SVGZ accepts an already compressed SVG, or a plain SVG mislabeled as SVGZ.
            try (InputStream data = (svg && compressed || !svg && !encode)
                        ? new GZIPInputStream(input) : input;
                 OutputStream result = encode ? new LevelGzip(output, level) : output) {
                new Budget().copy(data, result, check, null);
            }
        }
    }

    static void writeZipEntry(ZipOutputStream out, File source, String path, int level,
            Budget budget, Runnable check) throws IOException {
        ZipEntry entry = new ZipEntry(path);
        if (level == 0) {
            CRC32 crc = new CRC32();
            try (InputStream input = new FileInputStream(source)) {
                long length = new Budget().copy(input, new OutputStream() {
                    @Override public void write(int value) {}
                    @Override public void write(byte[] buffer, int offset, int count) {}
                }, check, crc);
                entry.setSize(length);
                entry.setCrc(crc.getValue());
            }
            entry.setMethod(ZipEntry.STORED);
        }
        out.putNextEntry(entry);
        try (InputStream input = new FileInputStream(source)) {
            budget.copy(input, out, check, null);
        }
        out.closeEntry();
    }

    static void readZipEntry(ZipFile archive, ZipEntry entry, File target, Budget budget,
            Runnable check) throws IOException {
        CRC32 crc = new CRC32();
        try (InputStream input = archive.getInputStream(entry);
             OutputStream output = new FileOutputStream(target)) {
            if (budget.copy(input, output, check, crc) != entry.getSize() || crc.getValue() != entry.getCrc())
                throw new IOException("ZIP entry failed integrity check");
        }
    }
}
