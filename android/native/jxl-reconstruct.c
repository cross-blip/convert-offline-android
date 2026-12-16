#define _POSIX_C_SOURCE 200809L
#include <jxl/cms.h>
#include <jxl/decode.h>
#include <jxl/encode.h>

#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

enum { MAX_FILE = 256 * 1024 * 1024, MAX_PIXELS = 120 * 1000 * 1000 };


static int reconstruct(const unsigned char *data, size_t size, FILE *output) {
    JxlDecoder *decoder = JxlDecoderCreate(NULL);
    if (!decoder) return 0;
    int has_jpeg = 0, complete = 0, ok = 0;
    size_t produced = 0, capacity = 64 * 1024;
    unsigned char *buffer = malloc(capacity);
    if (!buffer) goto done;
    if (JxlDecoderSubscribeEvents(decoder, JXL_DEC_BASIC_INFO |
            JXL_DEC_JPEG_RECONSTRUCTION | JXL_DEC_FULL_IMAGE | JXL_DEC_BOX) != JXL_DEC_SUCCESS ||
        JxlDecoderSetInput(decoder, data, size) != JXL_DEC_SUCCESS) goto done;
    JxlDecoderCloseInput(decoder);
    for (;;) {
        JxlDecoderStatus status = JxlDecoderProcessInput(decoder);
        if (status == JXL_DEC_BASIC_INFO) {
            JxlBasicInfo info;
            if (JxlDecoderGetBasicInfo(decoder, &info) != JXL_DEC_SUCCESS ||
                (uint64_t)info.xsize * info.ysize > MAX_PIXELS) goto done;
        } else if (status == JXL_DEC_JPEG_RECONSTRUCTION) {
            if (has_jpeg || JxlDecoderSetJPEGBuffer(decoder, buffer, capacity) != JXL_DEC_SUCCESS)
                goto done;
            has_jpeg = 1;
        } else if (status == JXL_DEC_JPEG_NEED_MORE_OUTPUT || status == JXL_DEC_SUCCESS) {
            if (!has_jpeg) goto done;
            size_t used = capacity - JxlDecoderReleaseJPEGBuffer(decoder);
            if (used > MAX_FILE - produced || fwrite(buffer, 1, used, output) != used) goto done;
            produced += used;
            if (status == JXL_DEC_SUCCESS) {
                ok = complete && produced > 0;
                goto done;
            }
            if (!used) {
                if (capacity >= MAX_FILE) goto done;
                unsigned char *larger = realloc(buffer, capacity * 2);
                if (!larger) goto done;
                buffer = larger;
                capacity *= 2;
            }
            if (JxlDecoderSetJPEGBuffer(decoder, buffer, capacity) != JXL_DEC_SUCCESS) goto done;
        } else if (status == JXL_DEC_FULL_IMAGE) {
            if (!has_jpeg || complete) goto done;
            complete = 1;
        } else if (status != JXL_DEC_BOX) {
            goto done;
        }
    }
done:
    JxlDecoderDestroy(decoder);
    free(buffer);
    return ok;
}

/* Write the first displayed frame as sRGB, flattening transparency onto white. */
struct PixelOutput {
    FILE *file;
    uint32_t width, height;
    off_t header;
    int failed;
};

static void write_pixels(void *opaque, size_t x, size_t y, size_t count, const void *pixels) {
    struct PixelOutput *out = opaque;
    if (out->failed) return;
    if (x > out->width || count > out->width - x || y >= out->height) {
        out->failed = 1;
        return;
    }
    const unsigned char *rgba = pixels;
    unsigned char rgb[3 * 1024];
    off_t offset = out->header + ((off_t)y * out->width + x) * 3;
    while (count) {
        size_t n = count > 1024 ? 1024 : count;
        for (size_t i = 0; i < n; i++) {
            unsigned a = rgba[4 * i + 3];
            for (size_t c = 0; c < 3; c++)
                rgb[3 * i + c] = (rgba[4 * i + c] * a + 255 * (255 - a) + 127) / 255;
        }
        if (pwrite(fileno(out->file), rgb, n * 3, offset) != (ssize_t)(n * 3)) {
            out->failed = 1;
            return;
        }
        offset += n * 3;
        rgba += n * 4;
        count -= n;
    }
}

static int decode_pixels(const unsigned char *data, size_t size, FILE *file) {
    JxlDecoder *decoder = JxlDecoderCreate(NULL);
    if (!decoder) return 0;
    int ok = 0;
    JxlBasicInfo info;
    struct PixelOutput out = {.file = file};
    const JxlPixelFormat format = {4, JXL_TYPE_UINT8, JXL_NATIVE_ENDIAN, 0};
    if (JxlDecoderSetCms(decoder, *JxlGetDefaultCms()) != JXL_DEC_SUCCESS ||
        JxlDecoderSetUnpremultiplyAlpha(decoder, JXL_TRUE) != JXL_DEC_SUCCESS ||
        JxlDecoderSubscribeEvents(decoder, JXL_DEC_BASIC_INFO | JXL_DEC_COLOR_ENCODING |
            JXL_DEC_FULL_IMAGE) != JXL_DEC_SUCCESS ||
        JxlDecoderSetInput(decoder, data, size) != JXL_DEC_SUCCESS) goto done;
    JxlDecoderCloseInput(decoder);
    for (;;) {
        switch (JxlDecoderProcessInput(decoder)) {
        case JXL_DEC_BASIC_INFO:
            if (JxlDecoderGetBasicInfo(decoder, &info) != JXL_DEC_SUCCESS ||
                !info.xsize || !info.ysize || (uint64_t)info.xsize * info.ysize > MAX_PIXELS)
                goto done;
            out.width = info.xsize;
            out.height = info.ysize;
            break;
        case JXL_DEC_COLOR_ENCODING: {
            if (!out.width) goto done;
            JxlColorEncoding srgb;
            JxlColorEncodingSetToSRGB(&srgb, info.num_color_channels == 1);
            if (JxlDecoderSetOutputColorProfile(decoder, &srgb, NULL, 0) != JXL_DEC_SUCCESS)
                goto done;
            break;
        }
        case JXL_DEC_NEED_IMAGE_OUT_BUFFER: {
            int header = fprintf(file, "P6\n%u %u\n255\n", out.width, out.height);
            if (header <= 0 || !out.width || fflush(file) != 0 ||
                JxlDecoderSetImageOutCallback(decoder, &format, write_pixels, &out) != JXL_DEC_SUCCESS)
                goto done;
            out.header = header;
            break;
        }
        case JXL_DEC_FULL_IMAGE: {
            struct stat result;
            ok = !out.failed && out.header && fstat(fileno(file), &result) == 0 &&
                result.st_size == out.header + (off_t)out.width * out.height * 3;
            goto done;
        }
        default:
            goto done;
        }
    }
done:
    JxlDecoderDestroy(decoder);
    return ok;
}

int main(int argc, char **argv) {
    int pixels = argc == 4 && strcmp(argv[1], "--pixels") == 0;
    if (!pixels && argc != 3) return 2;
    if (pixels) argv++;
    int fd = open(argv[1], O_RDONLY);
    if (fd < 0) return 1;
    struct stat file;
    if (fstat(fd, &file) != 0 || file.st_size <= 0 || file.st_size > MAX_FILE) {
        close(fd);
        return 1;
    }
    size_t size = (size_t)file.st_size;
    void *data = mmap(NULL, size, PROT_READ, MAP_PRIVATE, fd, 0);
    close(fd);
    if (data == MAP_FAILED) return 1;
    FILE *output = fopen(argv[2], "wbx");
    if (!output) {
        munmap(data, size);
        return 1;
    }
    int ok = pixels ? decode_pixels(data, size, output) : reconstruct(data, size, output);
    if (fclose(output) != 0) ok = 0;
    munmap(data, size);
    if (!ok) unlink(argv[2]);
    return ok ? 0 : 1;
}
