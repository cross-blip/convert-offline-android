#include <jni.h>
#include <stdio.h>
#include <libavcodec/avcodec.h>
#include <libavutil/opt.h>

enum { WIDTH = 192, HEIGHT = 128, MAX_OUTPUT = 262144 };
#define TRY(action) do { status = (action); if (status < 0) goto cleanup; } while (0)

static int drain(AVCodecContext *encoder, AVPacket *packet, FILE *file, size_t *bytes)
{
    int status;
    while ((status = avcodec_receive_packet(encoder, packet)) == 0) {
        if (packet->size <= 0 || (size_t)packet->size > MAX_OUTPUT - *bytes)
            return AVERROR(EFBIG);
        if (fwrite(packet->data, 1, packet->size, file) != (size_t)packet->size)
            return AVERROR(EIO);
        *bytes += packet->size;
        av_packet_unref(packet);
    }
    return status;
}

static int encode_hevc(const char *input_path, const char *output_path, int count)
{
    if (count < 1 || count > 4) return AVERROR(EINVAL);
    const AVCodec *codec = avcodec_find_encoder_by_name("libx265");
    if (!codec) return AVERROR_ENCODER_NOT_FOUND;
    AVCodecContext *encoder = avcodec_alloc_context3(codec);
    AVFrame *frame = av_frame_alloc();
    AVPacket *packet = av_packet_alloc();
    FILE *input = NULL, *output = NULL;
    size_t bytes = 0;
    int status = AVERROR(ENOMEM);
    if (!encoder || !frame || !packet) goto cleanup;
    input = fopen(input_path, "rb");
    output = fopen(output_path, "wb");
    if (!input || !output) { status = AVERROR(EIO); goto cleanup; }

    encoder->width = WIDTH;
    encoder->height = HEIGHT;
    encoder->time_base = (AVRational){1, 25};
    encoder->framerate = (AVRational){25, 1};
    encoder->pix_fmt = AV_PIX_FMT_YUV420P;
    encoder->thread_count = 2;
    TRY(av_opt_set(encoder->priv_data, "preset", "ultrafast", 0));
    TRY(av_opt_set(encoder->priv_data, "x265-params",
                   "lossless=1:pools=2:frame-threads=2:wpp=1:log-level=error", 0));
    TRY(avcodec_open2(encoder, codec, NULL));
    frame->width = WIDTH;
    frame->height = HEIGHT;
    frame->format = AV_PIX_FMT_YUV420P;
    TRY(av_frame_get_buffer(frame, 0));
    for (int i = 0; i < count; i++) {
        TRY(av_frame_make_writable(frame));
        for (int p = 0; p < 3; p++) {
            int rows = p ? HEIGHT/2 : HEIGHT;
            size_t cols = p ? WIDTH/2 : WIDTH;
            for (int row = 0; row < rows; row++) {
                if (fread(frame->data[p] + row * frame->linesize[p], 1, cols, input) != cols) {
                    status = AVERROR_INVALIDDATA;
                    goto cleanup;
                }
            }
        }
        frame->pts = i;
        TRY(avcodec_send_frame(encoder, frame));
        status = drain(encoder, packet, output, &bytes);
        if (status != AVERROR(EAGAIN)) goto cleanup;
    }
    TRY(avcodec_send_frame(encoder, NULL));
    status = drain(encoder, packet, output, &bytes);
    if (status == AVERROR_EOF) status = bytes ? 0 : AVERROR_INVALIDDATA;
cleanup:
    if (input) fclose(input);
    if (output && fclose(output) != 0 && status == 0) status = AVERROR(EIO);
    av_packet_free(&packet);
    av_frame_free(&frame);
    avcodec_free_context(&encoder);
    return status;
}

JNIEXPORT jint JNICALL Java_org_offlineconvert_android_NativeHevc_encodeHevc(
        JNIEnv *env, jclass type, jstring input_name, jstring output_name, jint count)
{
    (void)type;
    const char *input = (*env)->GetStringUTFChars(env, input_name, NULL);
    if (!input) return AVERROR(ENOMEM);
    const char *output = (*env)->GetStringUTFChars(env, output_name, NULL);
    int status = output ? encode_hevc(input, output, count) : AVERROR(ENOMEM);
    if (output) (*env)->ReleaseStringUTFChars(env, output_name, output);
    (*env)->ReleaseStringUTFChars(env, input_name, input);
    return status;
}
