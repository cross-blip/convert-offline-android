#include <archive.h>
#include <archive_entry.h>
#include <stdint.h>
#include <locale.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>

static void fail(const char *message) {
    fprintf(stderr, "%s\n", message ? message : "Archive conversion failed");
    exit(1);
}

static void require_ok(struct archive *a, int status) {
    if (status < ARCHIVE_OK) fail(archive_error_string(a));
}

/* Entry names are never used as local filesystem paths. */
static const char *entry_name(const char *path) {
    if (!path) fail("Missing archive entry name");
    while (!strncmp(path, "./", 2)) path += 2;
    if (*path == '/' || strchr(path, '\\') || strchr(path, ':')) fail("Unsafe archive entry name");
    for (const char *p = path; *p;) {
        const char *end = strchr(p, '/');
        size_t n = end ? (size_t)(end - p) : strlen(p);
        if ((n == 2 && !strncmp(p, "..", 2)) || !n) fail("Unsafe archive entry component");
        p += n + (end != NULL);
    }
    return path;
}

static void write_bytes(struct archive *out, const char *data, size_t len) {
    if (archive_write_data(out, data, len) != (la_ssize_t)len) fail(archive_error_string(out));
}

static void repack(struct archive *out, const char *source) {
    struct archive *in = archive_read_new();
    archive_read_support_filter_gzip(in);
    archive_read_support_filter_bzip2(in);
    archive_read_support_filter_xz(in);
    archive_read_support_filter_lzma(in);
    archive_read_support_filter_compress(in);
    archive_read_support_format_7zip(in);
    archive_read_support_format_ar(in);
    archive_read_support_format_cab(in);
    archive_read_support_format_cpio(in);
    archive_read_support_format_iso9660(in);
    archive_read_support_format_lha(in);
    archive_read_support_format_rar(in);
    archive_read_support_format_rar5(in);
    archive_read_support_format_tar(in);
    archive_read_support_format_zip(in);
    require_ok(in, archive_read_open_filename(in, source, 65536));
    struct archive_entry *entry;
    int status;
    while ((status = archive_read_next_header(in, &entry)) != ARCHIVE_EOF) {
        require_ok(in, status);
        const char *path = entry_name(archive_entry_pathname(entry));
        if (!*path || !strcmp(path, ".")) continue;
        if (archive_entry_hardlink(entry) || (archive_entry_filetype(entry) != AE_IFDIR &&
                archive_entry_filetype(entry) != AE_IFREG)) fail("Link or special entry cannot be converted");
        char *name = strdup(path);
        if (!name) fail("Out of memory");
        archive_entry_set_pathname(entry, name);
        free(name);
        require_ok(out, archive_write_header(out, entry));
        char buf[65536];
        la_ssize_t n;
        while ((n = archive_read_data(in, buf, sizeof(buf))) > 0) write_bytes(out, buf, (size_t)n);
        if (n < 0) fail(archive_error_string(in));
        require_ok(out, archive_write_finish_entry(out));
    }
    require_ok(in, archive_read_close(in));
    archive_read_free(in);
}

static void pack_file(struct archive *out, const char *source, const char *name) {
    struct stat st;
    if (stat(source, &st) || !S_ISREG(st.st_mode)) fail("Cannot open input");
    struct archive_entry *entry = archive_entry_new();
    archive_entry_set_pathname(entry, entry_name(name));
    archive_entry_set_filetype(entry, AE_IFREG);
    archive_entry_set_perm(entry, 0644);
    archive_entry_set_size(entry, st.st_size);
    require_ok(out, archive_write_header(out, entry));
    FILE *file = fopen(source, "rb");
    if (!file) fail("Cannot read input");
    char buf[65536];
    size_t n;
    while ((n = fread(buf, 1, sizeof(buf), file)) != 0) write_bytes(out, buf, n);
    if (ferror(file)) fail("Input read failed");
    fclose(file);
    require_ok(out, archive_write_finish_entry(out));
    archive_entry_free(entry);
}

int main(int argc, char **argv) {
    setlocale(LC_ALL, "C.UTF-8");
    if (argc < 5) fail("Expected output format, path, operation and input");
    struct archive *out = archive_write_new();
    const char *format = argv[1];
    if (!strcmp(format, "zip")) require_ok(out, archive_write_set_format_zip(out));
    else if (!strcmp(format, "7z")) require_ok(out, archive_write_set_format_7zip(out));
    else if (!strcmp(format, "cpio")) require_ok(out, archive_write_set_format_cpio_newc(out));
    else {
        require_ok(out, archive_write_set_format_pax_restricted(out));
        if (!strcmp(format, "tar.gz")) require_ok(out, archive_write_add_filter_gzip(out));
        else if (!strcmp(format, "tar.bz2")) require_ok(out, archive_write_add_filter_bzip2(out));
        else if (!strcmp(format, "tar.xz")) require_ok(out, archive_write_add_filter_xz(out));
        else if (strcmp(format, "tar")) fail("Unknown archive format");
    }
    require_ok(out, archive_write_open_filename(out, argv[2]));
    if (!strcmp(argv[3], "repack") && argc == 5) repack(out, argv[4]);
    else if (!strcmp(argv[3], "pack") && argc == 6) pack_file(out, argv[4], argv[5]);
    else fail("Unknown archive operation");
    require_ok(out, archive_write_close(out));
    archive_write_free(out);
    return 0;
}
