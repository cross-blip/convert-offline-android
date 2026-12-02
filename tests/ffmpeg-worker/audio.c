// One Emscripten module instance handles one file. The caller discards its heap after return.
#include <libavformat/avformat.h>
#include <libavcodec/avcodec.h>
#include <libavutil/samplefmt.h>
#include <stdio.h>
#define CHECK(call) do { int err = (call); if (err < 0) { fprintf(stderr, "%s: %s\n", #call, av_err2str(err)); return err; } } while (0)

int convert_pcm(int to_aiff) {
    AVFormatContext *in = NULL, *out = NULL;
    CHECK(avformat_open_input(&in, "input", NULL, NULL));
    CHECK(avformat_find_stream_info(in, NULL));
    const AVCodec *decoder = NULL;
    int index = av_find_best_stream(in, AVMEDIA_TYPE_AUDIO, -1, -1, &decoder, 0);
    CHECK(index);
    AVCodecContext *dec = avcodec_alloc_context3(decoder);
    if (!dec) return AVERROR(ENOMEM);
    CHECK(avcodec_parameters_to_context(dec, in->streams[index]->codecpar));
    dec->thread_count = 1;
    CHECK(avcodec_open2(dec, decoder, NULL));
    if (dec->sample_fmt != AV_SAMPLE_FMT_S16 ||
        (dec->codec_id != AV_CODEC_ID_PCM_S16BE && dec->codec_id != AV_CODEC_ID_PCM_S16LE))
        return AVERROR(ENOSYS);
    CHECK(avformat_alloc_output_context2(&out, NULL, to_aiff ? "aiff" : "wav", "output"));
    const AVCodec *encoder = avcodec_find_encoder(to_aiff ? AV_CODEC_ID_PCM_S16BE : AV_CODEC_ID_PCM_S16LE);
    if (!encoder) return AVERROR_ENCODER_NOT_FOUND;
    AVCodecContext *enc = avcodec_alloc_context3(encoder);
    AVStream *stream = avformat_new_stream(out, NULL);
    if (!enc || !stream) return AVERROR(ENOMEM);
    enc->sample_rate = dec->sample_rate;
    enc->time_base = (AVRational){1, enc->sample_rate};
    enc->sample_fmt = AV_SAMPLE_FMT_S16;
    CHECK(av_channel_layout_copy(&enc->ch_layout, &dec->ch_layout));
    CHECK(avcodec_open2(enc, encoder, NULL));
    stream->time_base = enc->time_base;
    CHECK(avcodec_parameters_from_context(stream->codecpar, enc));
    CHECK(avio_open(&out->pb, "output", AVIO_FLAG_WRITE));
    CHECK(avformat_write_header(out, NULL));
    AVPacket *pkt = av_packet_alloc(), *encoded = av_packet_alloc();
    AVFrame *frame = av_frame_alloc();
    if (!pkt || !encoded || !frame) return AVERROR(ENOMEM);
    int64_t pts = 0;
    int ret;
    while ((ret = av_read_frame(in, pkt)) >= 0) {
        if (pkt->stream_index == index) {
            CHECK(avcodec_send_packet(dec, pkt));
            while ((ret = avcodec_receive_frame(dec, frame)) >= 0) {
                frame->pts = pts;
                pts += frame->nb_samples;
                CHECK(avcodec_send_frame(enc, frame));
                CHECK(avcodec_receive_packet(enc, encoded));
                av_packet_rescale_ts(encoded, enc->time_base, stream->time_base);
                encoded->stream_index = stream->index;
                CHECK(av_interleaved_write_frame(out, encoded));
                av_frame_unref(frame);
            }
            if (ret != AVERROR(EAGAIN)) return ret;
        }
        av_packet_unref(pkt);
    }
    if (ret != AVERROR_EOF || !pts) return AVERROR_INVALIDDATA;
    CHECK(av_write_trailer(out));
    CHECK(avio_closep(&out->pb));
    return 0;
}
