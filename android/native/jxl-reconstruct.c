#include <jxl/decode.h>

#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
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

int main(int argc, char **argv) {
    if (argc != 3) return 2;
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
    int ok = reconstruct(data, size, output);
    if (fclose(output) != 0) ok = 0;
    munmap(data, size);
    if (!ok) unlink(argv[2]);
    return ok ? 0 : 1;
}
