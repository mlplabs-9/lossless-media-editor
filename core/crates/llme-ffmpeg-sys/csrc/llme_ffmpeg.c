#define _FILE_OFFSET_BITS 64
#include "llme_ffmpeg.h"

#include <errno.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/avutil.h>
#include <libavutil/channel_layout.h>
#include <libavutil/dict.h>
#include <libavutil/display.h>
#include <libavutil/error.h>
#include <libavutil/mathematics.h>
#include <libavutil/pixdesc.h>

#define LLME_IO_BUF_SIZE 65536

typedef struct {
    int fd;
    const volatile int32_t *cancel_flag;
    uint64_t bytes_transferred;
    int last_errno;
} FdIoCtx;

static void copy_str(char *dst, size_t dst_len, const char *src) {
    if (!dst || dst_len == 0) return;
    if (!src) { dst[0] = '\0'; return; }
    snprintf(dst, dst_len, "%s", src);
}

static void set_av_err(char *buf, size_t len, const char *prefix, int av_err) {
    if (!buf || len == 0) return;
    char tmp[128];
    av_strerror(av_err, tmp, sizeof(tmp));
    snprintf(buf, len, "%s: %s", prefix, tmp);
}

static int io_interrupt_cb(void *opaque) {
    FdIoCtx *io = (FdIoCtx *)opaque;
    return (io && io->cancel_flag && *io->cancel_flag) ? 1 : 0;
}

static int fd_read_packet(void *opaque, uint8_t *buf, int buf_size) {
    FdIoCtx *io = (FdIoCtx *)opaque;
    if (io->cancel_flag && *io->cancel_flag) return AVERROR_EXIT;
    ssize_t n;
    do {
        n = read(io->fd, buf, (size_t)buf_size);
    } while (n < 0 && errno == EINTR);
    if (n < 0) {
        io->last_errno = errno;
        return AVERROR(errno);
    }
    if (n == 0) return AVERROR_EOF;
    io->bytes_transferred += (uint64_t)n;
    return (int)n;
}

#if LIBAVFORMAT_VERSION_MAJOR >= 61
static int fd_write_packet(void *opaque, const uint8_t *buf, int buf_size) {
#else
static int fd_write_packet(void *opaque, uint8_t *buf, int buf_size) {
#endif
    FdIoCtx *io = (FdIoCtx *)opaque;
    if (io->cancel_flag && *io->cancel_flag) return AVERROR_EXIT;
    int total = 0;
    while (total < buf_size) {
        ssize_t n;
        do {
            n = write(io->fd, buf + total, (size_t)(buf_size - total));
        } while (n < 0 && errno == EINTR);
        if (n < 0) {
            io->last_errno = errno;
            return AVERROR(errno);
        }
        total += (int)n;
        io->bytes_transferred += (uint64_t)n;
    }
    return total;
}

static int64_t fd_seek(void *opaque, int64_t offset, int whence) {
    FdIoCtx *io = (FdIoCtx *)opaque;
    if (whence == AVSEEK_SIZE) {
        struct stat st;
        if (fstat(io->fd, &st) == 0 && st.st_size >= 0) {
            return (int64_t)st.st_size;
        }
        off_t cur = lseek(io->fd, 0, SEEK_CUR);
        if (cur < 0) return AVERROR(errno);
        off_t end = lseek(io->fd, 0, SEEK_END);
        lseek(io->fd, cur, SEEK_SET);
        return (end < 0) ? AVERROR(errno) : (int64_t)end;
    }
    int real_whence = whence & ~AVSEEK_FORCE;
    off_t res = lseek(io->fd, (off_t)offset, real_whence);
    if (res < 0) return AVERROR(errno);
    return (int64_t)res;
}

static int open_input_fd(
    int fd,
    const char *hint,
    const volatile int32_t *cancel_flag,
    AVFormatContext **out_ctx,
    AVIOContext **out_avio,
    FdIoCtx *io_ctx,
    char *err_buf,
    size_t err_buf_len
) {
    memset(io_ctx, 0, sizeof(*io_ctx));
    io_ctx->fd = fd;
    io_ctx->cancel_flag = cancel_flag;

    if (lseek(fd, 0, SEEK_SET) < 0 && errno != ESPIPE) {
        copy_str(err_buf, err_buf_len, "Cannot seek input file descriptor");
        return LLME_ERR_IO;
    }

    unsigned char *buf = (unsigned char *)av_malloc(LLME_IO_BUF_SIZE);
    if (!buf) {
        copy_str(err_buf, err_buf_len, "Out of memory allocating AVIO buffer");
        return LLME_ERR_FFMPEG;
    }

    AVIOContext *avio = avio_alloc_context(
        buf, LLME_IO_BUF_SIZE, 0, io_ctx, fd_read_packet, NULL, fd_seek
    );
    if (!avio) {
        av_free(buf);
        copy_str(err_buf, err_buf_len, "Failed to allocate input AVIOContext");
        return LLME_ERR_FFMPEG;
    }

    AVFormatContext *ctx = avformat_alloc_context();
    if (!ctx) {
        av_freep(&avio->buffer);
        avio_context_free(&avio);
        copy_str(err_buf, err_buf_len, "Failed to allocate AVFormatContext");
        return LLME_ERR_FFMPEG;
    }

    ctx->pb = avio;
    ctx->flags |= AVFMT_FLAG_CUSTOM_IO;
    ctx->interrupt_callback.callback = io_interrupt_cb;
    ctx->interrupt_callback.opaque = io_ctx;

    int ret = avformat_open_input(&ctx, hint ? hint : "", NULL, NULL);
    if (ret < 0) {
        av_freep(&avio->buffer);
        avio_context_free(&avio);
        set_av_err(err_buf, err_buf_len, "Cannot open media", ret);
        return LLME_ERR_INVALID_MEDIA;
    }

    ret = avformat_find_stream_info(ctx, NULL);
    if (ret < 0) {
        avformat_close_input(&ctx);
        av_freep(&avio->buffer);
        avio_context_free(&avio);
        set_av_err(err_buf, err_buf_len, "Cannot inspect stream info", ret);
        return LLME_ERR_INVALID_MEDIA;
    }

    *out_ctx = ctx;
    *out_avio = avio;
    return LLME_OK;
}

static void close_input_fd(AVFormatContext **ctx, AVIOContext **avio) {
    if (ctx && *ctx) avformat_close_input(ctx);
    if (avio && *avio) {
        av_freep(&(*avio)->buffer);
        avio_context_free(avio);
    }
}

static void detect_hdr(const AVCodecParameters *par, char *dst, size_t dst_len) {
#if LIBAVCODEC_VERSION_INT >= AV_VERSION_INT(60, 29, 100)
    if (av_packet_side_data_get(par->coded_side_data, par->nb_coded_side_data, AV_PKT_DATA_DOVI_CONF)) {
        copy_str(dst, dst_len, "Dolby Vision");
        return;
    }
    if (av_packet_side_data_get(par->coded_side_data, par->nb_coded_side_data, AV_PKT_DATA_DYNAMIC_HDR10_PLUS)) {
        copy_str(dst, dst_len, "HDR10+");
        return;
    }
#endif
    if (par->color_trc == AVCOL_TRC_SMPTE2084) {
        copy_str(dst, dst_len, "HDR10");
    } else if (par->color_trc == AVCOL_TRC_ARIB_STD_B67) {
        copy_str(dst, dst_len, "HLG");
    } else {
        copy_str(dst, dst_len, "SDR");
    }
}

static int32_t detect_rotation(const AVStream *st) {
#if LIBAVCODEC_VERSION_INT >= AV_VERSION_INT(60, 29, 100)
    const AVPacketSideData *sd = av_packet_side_data_get(
        st->codecpar->coded_side_data,
        st->codecpar->nb_coded_side_data,
        AV_PKT_DATA_DISPLAYMATRIX
    );
    if (sd && sd->size >= (size_t)(9 * sizeof(int32_t))) {
        double theta = av_display_rotation_get((const int32_t *)sd->data);
        if (!isnan(theta)) {
            int deg = (int)llround(-theta);
            return ((deg % 360) + 360) % 360;
        }
    }
#endif
    return 0;
}

int32_t llme_probe_fd(
    int32_t input_fd,
    const char *filename_hint,
    LlmeMediaInfo *out_info,
    char *err_buf,
    size_t err_buf_len
) {
    if (input_fd < 0 || !out_info) {
        copy_str(err_buf, err_buf_len, "Invalid probe arguments");
        return LLME_ERR_INVALID_ARG;
    }

    av_log_set_level(AV_LOG_QUIET);
    memset(out_info, 0, sizeof(*out_info));

    AVFormatContext *ctx = NULL;
    AVIOContext *avio = NULL;
    FdIoCtx io_ctx;
    int32_t rc = open_input_fd(input_fd, filename_hint, NULL, &ctx, &avio, &io_ctx, err_buf, err_buf_len);
    if (rc != LLME_OK) return rc;

    if (ctx->iformat) {
        copy_str(out_info->format_name, sizeof(out_info->format_name), ctx->iformat->name);
        copy_str(out_info->format_long_name, sizeof(out_info->format_long_name), ctx->iformat->long_name);
    }

    out_info->duration_us = (ctx->duration != AV_NOPTS_VALUE && ctx->duration > 0) ? ctx->duration : 0;
    struct stat st_buf;
    out_info->file_size = (fstat(input_fd, &st_buf) == 0 && st_buf.st_size >= 0) ? (int64_t)st_buf.st_size : 0;
    if (ctx->bit_rate > 0) {
        out_info->overall_bitrate = ctx->bit_rate;
    } else if (out_info->file_size > 0 && out_info->duration_us > 0) {
        out_info->overall_bitrate = (int64_t)(((double)out_info->file_size * 8.0 * 1000000.0) / (double)out_info->duration_us);
    }
    out_info->chapter_count = (int32_t)ctx->nb_chapters;

    if (ctx->nb_streams > 0) {
        out_info->tracks = (LlmeTrackInfo *)calloc(ctx->nb_streams, sizeof(LlmeTrackInfo));
        if (!out_info->tracks) {
            close_input_fd(&ctx, &avio);
            copy_str(err_buf, err_buf_len, "Out of memory allocating tracks");
            return LLME_ERR_FFMPEG;
        }
        out_info->track_count = (int32_t)ctx->nb_streams;

        for (unsigned int i = 0; i < ctx->nb_streams; i++) {
            const AVStream *s = ctx->streams[i];
            const AVCodecParameters *par = s->codecpar;
            LlmeTrackInfo *tr = &out_info->tracks[i];

            tr->stream_index = (int32_t)i;
            tr->codec_id = (int32_t)par->codec_id;
            tr->bitrate = par->bit_rate;
            tr->is_default = (s->disposition & AV_DISPOSITION_DEFAULT) ? 1 : 0;
            tr->is_forced = (s->disposition & AV_DISPOSITION_FORCED) ? 1 : 0;
            tr->is_attached_pic = (s->disposition & AV_DISPOSITION_ATTACHED_PIC) ? 1 : 0;

            const AVCodecDescriptor *desc = avcodec_descriptor_get(par->codec_id);
            if (desc) {
                copy_str(tr->codec_name, sizeof(tr->codec_name), desc->name);
                copy_str(tr->codec_long_name, sizeof(tr->codec_long_name), desc->long_name);
            } else {
                copy_str(tr->codec_name, sizeof(tr->codec_name), avcodec_get_name(par->codec_id));
            }

            AVDictionaryEntry *lang = av_dict_get(s->metadata, "language", NULL, 0);
            copy_str(tr->language, sizeof(tr->language), lang ? lang->value : "und");
            AVDictionaryEntry *title = av_dict_get(s->metadata, "title", NULL, 0);
            copy_str(tr->title, sizeof(tr->title), title ? title->value : "");

            if (tr->is_attached_pic) {
                tr->kind = LLME_TRACK_ATTACHMENT;
                out_info->attachment_count++;
            } else if (par->codec_type == AVMEDIA_TYPE_VIDEO) {
                tr->kind = LLME_TRACK_VIDEO;
                tr->width = par->width;
                tr->height = par->height;
                AVRational sar = (s->sample_aspect_ratio.num > 0) ? s->sample_aspect_ratio : par->sample_aspect_ratio;
                tr->sar_num = sar.num > 0 ? sar.num : 1;
                tr->sar_den = sar.den > 0 ? sar.den : 1;

                AVRational fr = s->avg_frame_rate.num > 0 && s->avg_frame_rate.den > 0
                    ? s->avg_frame_rate : s->r_frame_rate;
                tr->fps = (fr.num > 0 && fr.den > 0) ? av_q2d(fr) : 0.0;

                if (par->bits_per_raw_sample > 0) {
                    tr->bit_depth = par->bits_per_raw_sample;
                } else {
                    const AVPixFmtDescriptor *pdesc = av_pix_fmt_desc_get((enum AVPixelFormat)par->format);
                    tr->bit_depth = (pdesc && pdesc->nb_components > 0) ? pdesc->comp[0].depth : 8;
                }
                detect_hdr(par, tr->hdr_type, sizeof(tr->hdr_type));
                tr->rotation = detect_rotation(s);
            } else if (par->codec_type == AVMEDIA_TYPE_AUDIO) {
                tr->kind = LLME_TRACK_AUDIO;
                tr->channels = par->ch_layout.nb_channels;
                tr->sample_rate = par->sample_rate;
                av_channel_layout_describe(&par->ch_layout, tr->channel_layout, sizeof(tr->channel_layout));
            } else if (par->codec_type == AVMEDIA_TYPE_SUBTITLE) {
                tr->kind = LLME_TRACK_SUBTITLE;
                tr->is_bitmap_subtitle = (desc && (desc->props & AV_CODEC_PROP_BITMAP_SUB)) ? 1 : 0;
            } else if (par->codec_type == AVMEDIA_TYPE_ATTACHMENT) {
                tr->kind = LLME_TRACK_ATTACHMENT;
                out_info->attachment_count++;
            } else {
                tr->kind = LLME_TRACK_DATA;
            }
        }
    }

    close_input_fd(&ctx, &avio);
    return LLME_OK;
}

void llme_free_media_info(LlmeMediaInfo *info) {
    if (!info) return;
    free(info->tracks);
    info->tracks = NULL;
    info->track_count = 0;
}

int32_t llme_remux_fd(
    int32_t input_fd,
    const char *input_hint,
    int32_t output_fd,
    const char *output_format,
    const char *output_hint,
    const int32_t *keep_indices,
    int32_t keep_count,
    const volatile int32_t *cancel_flag,
    LlmeProgressFn progress_cb,
    void *user_data,
    LlmeRemuxStats *out_stats,
    char *err_buf,
    size_t err_buf_len
) {
    if (input_fd < 0 || output_fd < 0 || !keep_indices || keep_count <= 0) {
        copy_str(err_buf, err_buf_len, "Invalid remux arguments");
        return LLME_ERR_INVALID_ARG;
    }
    if (cancel_flag && *cancel_flag) {
        copy_str(err_buf, err_buf_len, "Cancelled before start");
        return LLME_ERR_CANCELLED;
    }

    av_log_set_level(AV_LOG_QUIET);
    if (out_stats) memset(out_stats, 0, sizeof(*out_stats));

    AVFormatContext *in_ctx = NULL;
    AVIOContext *in_avio = NULL;
    FdIoCtx in_io;
    int32_t rc = open_input_fd(input_fd, input_hint, cancel_flag, &in_ctx, &in_avio, &in_io, err_buf, err_buf_len);
    if (rc != LLME_OK) return rc;

    struct stat in_st_stat;
    int64_t in_size = (fstat(input_fd, &in_st_stat) == 0 && in_st_stat.st_size > 0) ? (int64_t)in_st_stat.st_size : 0;

    AVFormatContext *out_ctx = NULL;
    int ret = avformat_alloc_output_context2(&out_ctx, NULL, output_format, output_hint);
    if (ret < 0 || !out_ctx) {
        close_input_fd(&in_ctx, &in_avio);
        set_av_err(err_buf, err_buf_len, "Unsupported output container", ret);
        return LLME_ERR_UNSUPPORTED;
    }

    int *stream_map = (int *)malloc(in_ctx->nb_streams * sizeof(int));
    uint8_t *tx3g_to_srt = (uint8_t *)calloc(in_ctx->nb_streams, 1);
    if (!stream_map || !tx3g_to_srt) {
        free(stream_map);
        free(tx3g_to_srt);
        avformat_free_context(out_ctx);
        close_input_fd(&in_ctx, &in_avio);
        copy_str(err_buf, err_buf_len, "Out of memory");
        return LLME_ERR_FFMPEG;
    }
    for (unsigned int i = 0; i < in_ctx->nb_streams; i++) stream_map[i] = -1;

    int is_srt_out = out_ctx->oformat && out_ctx->oformat->name && strcmp(out_ctx->oformat->name, "srt") == 0;
    int out_idx = 0;

    for (int32_t k = 0; k < keep_count; k++) {
        int32_t idx = keep_indices[k];
        if (idx < 0 || (unsigned int)idx >= in_ctx->nb_streams) {
            rc = LLME_ERR_INVALID_ARG;
            copy_str(err_buf, err_buf_len, "Requested track index out of range");
            goto cleanup;
        }
        if (stream_map[idx] >= 0) continue;

        AVStream *in_st = in_ctx->streams[idx];
        AVStream *out_st = avformat_new_stream(out_ctx, NULL);
        if (!out_st) {
            rc = LLME_ERR_FFMPEG;
            copy_str(err_buf, err_buf_len, "Failed to allocate output stream");
            goto cleanup;
        }

        ret = avcodec_parameters_copy(out_st->codecpar, in_st->codecpar);
        if (ret < 0) {
            set_av_err(err_buf, err_buf_len, "Failed to copy stream parameters", ret);
            rc = LLME_ERR_FFMPEG;
            goto cleanup;
        }
        out_st->codecpar->codec_tag = 0;
        if (is_srt_out && in_st->codecpar->codec_id == AV_CODEC_ID_MOV_TEXT) {
            out_st->codecpar->codec_id = AV_CODEC_ID_SUBRIP;
            tx3g_to_srt[idx] = 1;
        }
        out_st->time_base = in_st->time_base;
        out_st->disposition = in_st->disposition;
        av_dict_copy(&out_st->metadata, in_st->metadata, 0);
        stream_map[idx] = out_idx++;
    }

    av_dict_copy(&out_ctx->metadata, in_ctx->metadata, 0);

    /* Preserve chapters when keeping multiple tracks or video */
    if (in_ctx->nb_chapters > 0 && keep_count > 1) {
        out_ctx->chapters = (AVChapter **)av_calloc(in_ctx->nb_chapters, sizeof(AVChapter *));
        if (out_ctx->chapters) {
            unsigned int ch_ok = 0;
            for (unsigned int c = 0; c < in_ctx->nb_chapters; c++) {
                AVChapter *src = in_ctx->chapters[c];
                AVChapter *dst = (AVChapter *)av_mallocz(sizeof(AVChapter));
                if (!dst) break;
                dst->id = src->id;
                dst->time_base = src->time_base;
                dst->start = src->start;
                dst->end = src->end;
                av_dict_copy(&dst->metadata, src->metadata, 0);
                out_ctx->chapters[ch_ok++] = dst;
            }
            out_ctx->nb_chapters = ch_ok;
        }
    }

    FdIoCtx out_io;
    memset(&out_io, 0, sizeof(out_io));
    out_io.fd = output_fd;
    out_io.cancel_flag = cancel_flag;

    if (lseek(output_fd, 0, SEEK_SET) < 0 && errno != ESPIPE) {
        copy_str(err_buf, err_buf_len, "Cannot seek output file descriptor");
        rc = LLME_ERR_IO;
        goto cleanup;
    }

    unsigned char *out_buf = (unsigned char *)av_malloc(LLME_IO_BUF_SIZE);
    AVIOContext *out_avio = out_buf ? avio_alloc_context(
        out_buf, LLME_IO_BUF_SIZE, 1, &out_io, NULL, fd_write_packet, fd_seek
    ) : NULL;
    if (!out_avio) {
        if (out_buf) av_free(out_buf);
        copy_str(err_buf, err_buf_len, "Failed to allocate output AVIOContext");
        rc = LLME_ERR_FFMPEG;
        goto cleanup;
    }

    out_ctx->pb = out_avio;
    out_ctx->flags |= AVFMT_FLAG_CUSTOM_IO;
    out_ctx->interrupt_callback.callback = io_interrupt_cb;
    out_ctx->interrupt_callback.opaque = &out_io;

    ret = avformat_write_header(out_ctx, NULL);
    if (ret < 0) {
        set_av_err(err_buf, err_buf_len, "Container does not accept selected track(s)", ret);
        rc = (out_io.last_errno == ENOSPC) ? LLME_ERR_NO_SPACE : LLME_ERR_UNSUPPORTED;
        goto cleanup_out_avio;
    }

    AVPacket *pkt = av_packet_alloc();
    if (!pkt) {
        copy_str(err_buf, err_buf_len, "Out of memory allocating AVPacket");
        rc = LLME_ERR_FFMPEG;
        goto cleanup_out_avio;
    }

    uint64_t packets_copied = 0;
    while (1) {
        if (cancel_flag && *cancel_flag) {
            copy_str(err_buf, err_buf_len, "Operation cancelled by user");
            rc = LLME_ERR_CANCELLED;
            break;
        }

        ret = av_read_frame(in_ctx, pkt);
        if (ret == AVERROR_EOF) {
            rc = LLME_OK;
            break;
        }
        if (ret < 0) {
            if (cancel_flag && *cancel_flag) {
                copy_str(err_buf, err_buf_len, "Operation cancelled by user");
                rc = LLME_ERR_CANCELLED;
            } else {
                set_av_err(err_buf, err_buf_len, "Read error during stream copy", ret);
                rc = LLME_ERR_IO;
            }
            break;
        }

        int mapped = (pkt->stream_index >= 0 && (unsigned int)pkt->stream_index < in_ctx->nb_streams)
            ? stream_map[pkt->stream_index] : -1;
        if (mapped < 0) {
            av_packet_unref(pkt);
            continue;
        }

        AVStream *in_st = in_ctx->streams[pkt->stream_index];
        AVStream *out_st = out_ctx->streams[mapped];

        if (tx3g_to_srt[pkt->stream_index] && pkt->size >= 2) {
            int txt_len = ((int)pkt->data[0] << 8) | (int)pkt->data[1];
            if (txt_len > pkt->size - 2) txt_len = pkt->size - 2;
            memmove(pkt->data, pkt->data + 2, (size_t)txt_len);
            pkt->size = txt_len;
        }

        int64_t raw_pts = (pkt->pts != AV_NOPTS_VALUE) ? pkt->pts : pkt->dts;
        av_packet_rescale_ts(pkt, in_st->time_base, out_st->time_base);
        pkt->pos = -1;
        pkt->stream_index = mapped;

        ret = av_interleaved_write_frame(out_ctx, pkt);
        av_packet_unref(pkt);
        if (ret < 0) {
            if (cancel_flag && *cancel_flag) {
                copy_str(err_buf, err_buf_len, "Operation cancelled by user");
                rc = LLME_ERR_CANCELLED;
            } else if (out_io.last_errno == ENOSPC || ret == AVERROR(ENOSPC)) {
                copy_str(err_buf, err_buf_len, "Not enough storage space while writing output");
                rc = LLME_ERR_NO_SPACE;
            } else {
                set_av_err(err_buf, err_buf_len, "Write error during stream copy", ret);
                rc = LLME_ERR_IO;
            }
            break;
        }

        packets_copied++;
        if (progress_cb && (packets_copied % 128 == 0)) {
            double pct = 0.0;
            if (in_ctx->duration > 0 && raw_pts != AV_NOPTS_VALUE && raw_pts >= 0) {
                double t_us = (double)av_rescale_q(raw_pts, in_st->time_base, (AVRational){1, 1000000});
                pct = (t_us / (double)in_ctx->duration) * 100.0;
            } else if (in_size > 0) {
                pct = ((double)in_io.bytes_transferred / (double)in_size) * 100.0;
            }
            if (pct < 0.0) pct = 0.0;
            if (pct > 99.5) pct = 99.5;
            progress_cb(user_data, pct, out_io.bytes_transferred, packets_copied);
        }
    }

    av_packet_free(&pkt);

    if (rc == LLME_OK) {
        ret = av_write_trailer(out_ctx);
        avio_flush(out_ctx->pb);
        if (ret < 0) {
            if (out_io.last_errno == ENOSPC || ret == AVERROR(ENOSPC)) {
                copy_str(err_buf, err_buf_len, "Not enough storage space writing file trailer");
                rc = LLME_ERR_NO_SPACE;
            } else {
                set_av_err(err_buf, err_buf_len, "Failed to finalize output container", ret);
                rc = LLME_ERR_IO;
            }
        } else {
            if (out_stats) {
                out_stats->bytes_written = out_io.bytes_transferred;
                out_stats->packets_copied = packets_copied;
            }
            if (progress_cb) {
                progress_cb(user_data, 100.0, out_io.bytes_transferred, packets_copied);
            }
        }
    }

cleanup_out_avio:
    avformat_free_context(out_ctx);
    out_ctx = NULL;
    av_freep(&out_avio->buffer);
    avio_context_free(&out_avio);

cleanup:
    if (out_ctx) avformat_free_context(out_ctx);
    free(stream_map);
    free(tx3g_to_srt);
    close_input_fd(&in_ctx, &in_avio);
    return rc;
}

const char *llme_ffmpeg_version(void) {
    return av_version_info();
}
