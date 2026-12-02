#include <jni.h>
#include <libavformat/avformat.h>
#include <libavutil/mem.h>

#define TRY(action) do { status = (action); if (status < 0) goto cleanup; } while (0)

static int convert_pcm(const char *input, const char *output)
{
    AVFormatContext *in = NULL, *out = NULL;
    AVPacket *packet = av_packet_alloc();
    AVStream *from = NULL, *to = NULL;
    int status = AVERROR(ENOMEM);
    if (!packet) goto cleanup;

    TRY(avformat_open_input(&in, input, av_find_input_format("wav"), NULL));
    TRY(avformat_find_stream_info(in, NULL));
    if (in->nb_streams != 1 || in->streams[0]->codecpar->codec_id != AV_CODEC_ID_PCM_S16LE) {
        status = AVERROR_INVALIDDATA;
        goto cleanup;
    }
    from = in->streams[0];
    TRY(avformat_alloc_output_context2(&out, NULL, "aiff", output));
    out->flags |= AVFMT_FLAG_BITEXACT;
    to = avformat_new_stream(out, NULL);
    if (!to) {
        status = AVERROR(ENOMEM);
        goto cleanup;
    }
    TRY(avcodec_parameters_copy(to->codecpar, from->codecpar));
    to->codecpar->codec_id = AV_CODEC_ID_PCM_S16BE;
    to->codecpar->codec_tag = 0;
    to->time_base = from->time_base;
    TRY(avio_open(&out->pb, output, AVIO_FLAG_WRITE));
    TRY(avformat_write_header(out, NULL));

    while ((status = av_read_frame(in, packet)) >= 0) {
        if (packet->size < 0 || packet->size % 2) {
            status = AVERROR_INVALIDDATA;
            goto cleanup;
        }
        TRY(av_packet_make_writable(packet));
        for (int i = 0; i < packet->size; i += 2) {
            uint8_t low = packet->data[i];
            packet->data[i] = packet->data[i + 1];
            packet->data[i + 1] = low;
        }
        av_packet_rescale_ts(packet, from->time_base, to->time_base);
        packet->pos = -1;
        TRY(av_interleaved_write_frame(out, packet));
    }
    if (status != AVERROR_EOF) goto cleanup;
    TRY(av_write_trailer(out));
    TRY(avio_closep(&out->pb));

cleanup:
    av_packet_free(&packet);
    avformat_close_input(&in);
    if (out) {
        if (out->pb) avio_closep(&out->pb);
        avformat_free_context(out);
    }
    return status;
}

JNIEXPORT jint JNICALL Java_org_offlineconvert_android_NativePcm_wavToAiff(
        JNIEnv *env, jclass type, jstring input_name, jstring output_name)
{
    (void)type;
    const char *input = (*env)->GetStringUTFChars(env, input_name, NULL);
    if (!input) return AVERROR(ENOMEM);
    const char *output = (*env)->GetStringUTFChars(env, output_name, NULL);
    int status = output ? convert_pcm(input, output) : AVERROR(ENOMEM);
    if (output) (*env)->ReleaseStringUTFChars(env, output_name, output);
    (*env)->ReleaseStringUTFChars(env, input_name, input);
    return status;
}
