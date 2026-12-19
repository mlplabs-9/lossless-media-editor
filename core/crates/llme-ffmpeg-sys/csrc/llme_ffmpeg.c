#define _FILE_OFFSET_BITS 64
#include "llme_ffmpeg.h"

#include <errno.h>
#include <math.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/time.h>
#include <libavutil/avutil.h>
#include <libavutil/channel_layout.h>
#include <libavutil/dict.h>
#include <libavutil/display.h>
#include <libavutil/error.h>
#include <libavutil/mathematics.h>
#include <libavutil/pixdesc.h>

#define LLME_IO_BUF_SIZE 65536
#define LLME_REORDER_CAP 16

#if defined(__STDC_VERSION__) && __STDC_VERSION__ >= 201112L
static _Thread_local char g_last_av_err[256] = {0};
#else
static __thread char g_last_av_err[256] = {0};
#endif

static void llme_av_log_cb(void *ptr, int level, const char *fmt, va_list vl) {
    (void)ptr;
    if (level > AV_LOG_ERROR) return;
    char line[256];
    vsnprintf(line, sizeof(line), fmt, vl);
    size_t n = strlen(line);
    while (n > 0 && (line[n - 1] == '\n' || line[n - 1] == '\r')) {
        line[--n] = '\0';
    }
    if (n > 0) {
        snprintf(g_last_av_err, sizeof(g_last_av_err), "%s", line);
    }
}

typedef struct {
    int fd;
    const volatile int32_t *cancel_flag;
    uint64_t bytes_transferred;
    int last_errno;
} FdIoCtx;

typedef struct {
    int is_video;
    int is_subtitle;
    AVRational in_tb;
    AVRational out_tb;
    AVRational fps;
    int64_t last_dts;
    int has_last_dts;

    /* Lookahead reorder buffer for video streams with missing/B-frame DTS */
    AVPacket *q[LLME_REORDER_CAP];
    int64_t q_raw_pts[LLME_REORDER_CAP];
    int q_len;
    int64_t pts_pool[LLME_REORDER_CAP * 2];
    int pool_len;
    int mode_decided;
    int use_pts_pool;
    int64_t frame_dur;
} StreamTsState;

static void copy_str(char *dst, size_t dst_len, const char *src) {
    if (!dst || dst_len == 0) return;
    if (!src) { dst[0] = '\0'; return; }
    snprintf(dst, dst_len, "%s", src);
}

static void set_av_err(char *buf, size_t len, const char *prefix, int av_err) {
    if (!buf || len == 0) return;
    char tmp[128];
    av_strerror(av_err, tmp, sizeof(tmp));
    if (g_last_av_err[0] != '\0') {
        snprintf(buf, len, "%s: %s (%s)", prefix, tmp, g_last_av_err);
    } else {
        snprintf(buf, len, "%s: %s", prefix, tmp);
    }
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

    g_last_av_err[0] = '\0';
    av_log_set_level(AV_LOG_ERROR);
    av_log_set_callback(llme_av_log_cb);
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
    if (ctx->nb_chapters > 0) {
        out_info->chapters = (LlmeChapterInfo *)calloc(ctx->nb_chapters, sizeof(LlmeChapterInfo));
        if (out_info->chapters) {
            int64_t base_us = (ctx->start_time != AV_NOPTS_VALUE && ctx->start_time > 0) ? ctx->start_time : 0;
            for (unsigned int ci = 0; ci < ctx->nb_chapters; ci++) {
                const AVChapter *ch = ctx->chapters[ci];
                LlmeChapterInfo *dst = &out_info->chapters[ci];
                AVDictionaryEntry *ctitle = av_dict_get(ch->metadata, "title", NULL, 0);
                if (ctitle && ctitle->value && ctitle->value[0] != '\0') {
                    copy_str(dst->title, sizeof(dst->title), ctitle->value);
                } else {
                    snprintf(dst->title, sizeof(dst->title), "Chapter %u", ci + 1);
                }
                int64_t s_us = av_rescale_q(ch->start, ch->time_base, (AVRational){1, 1000000}) - base_us;
                int64_t e_us = av_rescale_q(ch->end, ch->time_base, (AVRational){1, 1000000}) - base_us;
                if (s_us < 0) s_us = 0;
                if (e_us < s_us) e_us = s_us;
                dst->start_us = s_us;
                dst->end_us = e_us;
            }
        }
    }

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
    free(info->chapters);
    info->chapters = NULL;
    info->chapter_count = 0;
}

static void pts_pool_insert(StreamTsState *s, int64_t val) {
    if (s->pool_len >= LLME_REORDER_CAP * 2) return;
    int pos = s->pool_len;
    while (pos > 0 && s->pts_pool[pos - 1] > val) {
        s->pts_pool[pos] = s->pts_pool[pos - 1];
        pos--;
    }
    s->pts_pool[pos] = val;
    s->pool_len++;
}

static int64_t pts_pool_pop_min(StreamTsState *s) {
    if (s->pool_len <= 0) return AV_NOPTS_VALUE;
    int64_t v = s->pts_pool[0];
    s->pool_len--;
    if (s->pool_len > 0) {
        memmove(&s->pts_pool[0], &s->pts_pool[1], (size_t)s->pool_len * sizeof(int64_t));
    }
    return v;
}

static void decide_video_ts_mode(StreamTsState *s) {
    if (s->mode_decided || s->q_len == 0) return;
    s->mode_decided = 1;

    int needs_recon = 0;
    int64_t prev_d = AV_NOPTS_VALUE;
    for (int i = 0; i < s->q_len; i++) {
        AVPacket *p = s->q[i];
        if (p->dts == AV_NOPTS_VALUE) {
            needs_recon = 1;
            break;
        }
        if (p->pts != AV_NOPTS_VALUE && p->pts < p->dts) {
            needs_recon = 1;
            break;
        }
        if (prev_d != AV_NOPTS_VALUE && p->dts <= prev_d) {
            needs_recon = 1;
            break;
        }
        prev_d = p->dts;
    }

    if (!needs_recon) {
        s->use_pts_pool = 0;
        return;
    }

    s->use_pts_pool = 1;
    s->pool_len = 0;
    for (int i = 0; i < s->q_len; i++) {
        int64_t pval = (s->q[i]->pts != AV_NOPTS_VALUE) ? s->q[i]->pts :
                       (s->q[i]->dts != AV_NOPTS_VALUE ? s->q[i]->dts : (int64_t)i);
        pts_pool_insert(s, pval);
    }

    int max_reorder = 0;
    for (int i = 0; i < s->q_len; i++) {
        int64_t pi = s->q[i]->pts;
        if (pi == AV_NOPTS_VALUE) continue;
        int smaller_after = 0;
        for (int j = i + 1; j < s->q_len; j++) {
            int64_t pj = s->q[j]->pts;
            if (pj != AV_NOPTS_VALUE && pj < pi) smaller_after++;
        }
        if (smaller_after > max_reorder) max_reorder = smaller_after;
    }

    int64_t dur = 0;
    for (int i = 0; i + 1 < s->pool_len; i++) {
        int64_t diff = s->pts_pool[i + 1] - s->pts_pool[i];
        if (diff > 0 && (dur == 0 || diff < dur)) dur = diff;
    }
    if (dur <= 0 && s->fps.num > 0 && s->fps.den > 0 && s->out_tb.num > 0 && s->out_tb.den > 0) {
        dur = av_rescale_q(1, (AVRational){s->fps.den, s->fps.num}, s->out_tb);
    }
    if (dur <= 0) dur = 1;
    s->frame_dur = dur;

    /* Add reorder margin so mid-movie B-pyramid depth changes stay dts <= pts without altering PTS */
    int delay = (max_reorder > 0) ? (max_reorder + 3) : 0;
    if (delay >= LLME_REORDER_CAP) delay = LLME_REORDER_CAP - 1;
    if (delay > 0 && s->pool_len > 0) {
        int64_t first_pts = s->pts_pool[0];
        memmove(&s->pts_pool[delay], &s->pts_pool[0], (size_t)s->pool_len * sizeof(int64_t));
        for (int d = 0; d < delay; d++) {
            s->pts_pool[d] = first_pts - (int64_t)(delay - d) * s->frame_dur;
        }
        s->pool_len += delay;
    }
}

typedef struct {
    int64_t total_duration_us;
    int64_t base_start_us;
    int64_t total_input_bytes;
    double max_pct;
    int64_t last_emit_ms;
} ProgressTracker;

static void maybe_emit_progress(
    ProgressTracker *prog,
    int64_t pkt_time_us,
    uint64_t total_read_bytes,
    uint64_t out_bytes_written,
    uint64_t packets_copied,
    LlmeProgressFn progress_cb,
    void *user_data,
    int force_first
) {
    if (!progress_cb || !prog) return;
    int64_t now_ms = av_gettime_relative() / 1000;
    if (!force_first && (now_ms - prog->last_emit_ms) < 33) return;

    double pct = prog->max_pct;
    if (prog->total_duration_us > 0 && pkt_time_us != AV_NOPTS_VALUE) {
        int64_t rel_us = pkt_time_us - prog->base_start_us;
        if (rel_us < 0) rel_us = 0;
        pct = ((double)rel_us / (double)prog->total_duration_us) * 100.0;
    } else if (prog->total_input_bytes > 0) {
        pct = ((double)total_read_bytes / (double)prog->total_input_bytes) * 100.0;
    }

    if (pct < prog->max_pct) pct = prog->max_pct;
    if (pct > 99.5) pct = 99.5;
    prog->max_pct = pct;
    prog->last_emit_ms = now_ms;
    progress_cb(user_data, pct, out_bytes_written, packets_copied);
}

static int32_t write_packet_guarded(
    AVFormatContext *out_ctx,
    StreamTsState *ts,
    AVPacket *pkt,
    ProgressTracker *prog,
    uint64_t total_read_bytes,
    const FdIoCtx *out_io,
    const volatile int32_t *cancel_flag,
    LlmeProgressFn progress_cb,
    void *user_data,
    uint64_t *packets_copied,
    char *err_buf,
    size_t err_buf_len
) {
    if (pkt->dts == AV_NOPTS_VALUE && pkt->pts != AV_NOPTS_VALUE) {
        pkt->dts = pkt->pts;
    } else if (pkt->pts == AV_NOPTS_VALUE && pkt->dts != AV_NOPTS_VALUE) {
        pkt->pts = pkt->dts;
    } else if (pkt->pts == AV_NOPTS_VALUE && pkt->dts == AV_NOPTS_VALUE) {
        pkt->dts = pkt->pts = ts->has_last_dts ? (ts->last_dts + 1) : 0;
    }

    if (ts->has_last_dts) {
        if (ts->is_subtitle) {
            if (pkt->dts < ts->last_dts) pkt->dts = ts->last_dts;
        } else {
            if (pkt->dts <= ts->last_dts) pkt->dts = ts->last_dts + 1;
        }
    }
    if (pkt->pts != AV_NOPTS_VALUE && pkt->pts < pkt->dts) {
        pkt->pts = pkt->dts;
    }

    ts->last_dts = pkt->dts;
    ts->has_last_dts = 1;

    int64_t pkt_time_us = av_rescale_q(pkt->dts, ts->out_tb, (AVRational){1, 1000000});

    g_last_av_err[0] = '\0';
    int ret = av_interleaved_write_frame(out_ctx, pkt);
    if (ret < 0) {
        if (cancel_flag && *cancel_flag) {
            copy_str(err_buf, err_buf_len, "Operation cancelled by user");
            return LLME_ERR_CANCELLED;
        }
        if (out_io->last_errno == ENOSPC || ret == AVERROR(ENOSPC)) {
            copy_str(err_buf, err_buf_len, "Not enough storage space while writing output");
            return LLME_ERR_NO_SPACE;
        }
        set_av_err(err_buf, err_buf_len, "Write error during stream copy", ret);
        return LLME_ERR_IO;
    }

    (*packets_copied)++;
    maybe_emit_progress(
        prog, pkt_time_us, total_read_bytes, out_io->bytes_transferred,
        *packets_copied, progress_cb, user_data, (*packets_copied == 1 || (*packets_copied % 256 == 0))
    );
    return LLME_OK;
}

static int32_t pop_and_write_one_video(
    AVFormatContext *out_ctx,
    StreamTsState *ts,
    ProgressTracker *prog,
    uint64_t total_read_bytes,
    const FdIoCtx *out_io,
    const volatile int32_t *cancel_flag,
    LlmeProgressFn progress_cb,
    void *user_data,
    uint64_t *packets_copied,
    char *err_buf,
    size_t err_buf_len
) {
    if (ts->q_len <= 0) return LLME_OK;
    AVPacket *p = ts->q[0];
    ts->q_len--;
    if (ts->q_len > 0) {
        memmove(&ts->q[0], &ts->q[1], (size_t)ts->q_len * sizeof(AVPacket *));
        memmove(&ts->q_raw_pts[0], &ts->q_raw_pts[1], (size_t)ts->q_len * sizeof(int64_t));
    }

    if (ts->use_pts_pool) {
        int64_t dts = pts_pool_pop_min(ts);
        if (dts != AV_NOPTS_VALUE) {
            p->dts = dts;
        }
    }

    int32_t rc = write_packet_guarded(
        out_ctx, ts, p, prog, total_read_bytes, out_io,
        cancel_flag, progress_cb, user_data, packets_copied, err_buf, err_buf_len
    );
    av_packet_free(&p);
    return rc;
}

int32_t llme_find_keyframes_fd(
    int32_t input_fd,
    const char *filename_hint,
    int32_t video_stream_index,
    int64_t target_us,
    LlmeKeyframePair *out_pair,
    char *err_buf,
    size_t err_buf_len
) {
    if (input_fd < 0 || !out_pair) {
        copy_str(err_buf, err_buf_len, "Invalid keyframe lookup arguments");
        return LLME_ERR_INVALID_ARG;
    }
    memset(out_pair, 0, sizeof(*out_pair));

    AVFormatContext *ctx = NULL;
    AVIOContext *avio = NULL;
    FdIoCtx io_ctx;
    int32_t rc = open_input_fd(input_fd, filename_hint, NULL, &ctx, &avio, &io_ctx, err_buf, err_buf_len);
    if (rc != LLME_OK) return rc;

    int v_idx = -1;
    if (video_stream_index >= 0 && (unsigned int)video_stream_index < ctx->nb_streams) {
        const AVStream *s = ctx->streams[video_stream_index];
        if (s->codecpar->codec_type == AVMEDIA_TYPE_VIDEO && !(s->disposition & AV_DISPOSITION_ATTACHED_PIC)) {
            v_idx = video_stream_index;
        }
    }
    if (v_idx < 0) {
        for (unsigned int i = 0; i < ctx->nb_streams; i++) {
            const AVStream *s = ctx->streams[i];
            if (s->codecpar->codec_type == AVMEDIA_TYPE_VIDEO && !(s->disposition & AV_DISPOSITION_ATTACHED_PIC)) {
                v_idx = (int)i;
                break;
            }
        }
    }

    int64_t dur_us = (ctx->duration != AV_NOPTS_VALUE && ctx->duration > 0) ? ctx->duration : 0;
    int64_t base_us = (ctx->start_time != AV_NOPTS_VALUE && ctx->start_time > 0) ? ctx->start_time : 0;
    int64_t clamped = target_us < 0 ? 0 : target_us;
    if (dur_us > 0 && clamped > dur_us) clamped = dur_us;

    if (v_idx < 0) {
        out_pair->has_video = 0;
        out_pair->is_exact = 1;
        out_pair->prev_keyframe_us = clamped;
        out_pair->next_keyframe_us = clamped;
        close_input_fd(&ctx, &avio);
        return LLME_OK;
    }

    out_pair->has_video = 1;
    if (clamped == 0 || (dur_us > 0 && clamped >= dur_us)) {
        out_pair->is_exact = 1;
        out_pair->prev_keyframe_us = clamped;
        out_pair->next_keyframe_us = clamped;
        close_input_fd(&ctx, &avio);
        return LLME_OK;
    }

    AVStream *vst = ctx->streams[v_idx];
    AVPacket *pkt = av_packet_alloc();
    if (!pkt) {
        close_input_fd(&ctx, &avio);
        copy_str(err_buf, err_buf_len, "Out of memory allocating packet");
        return LLME_ERR_FFMPEG;
    }

    int have_prev = 0;
    int have_next = 0;
    int64_t prev_us = 0;
    int64_t next_us = (dur_us > 0) ? dur_us : clamped;

    int64_t abs_target_us = base_us + clamped;
    int64_t seek_back_us = abs_target_us;

    for (int attempt = 0; attempt < 2; attempt++) {
        if (attempt == 1) {
            seek_back_us = abs_target_us - 15000000LL;
            if (seek_back_us < base_us) seek_back_us = base_us;
        }
        int64_t seek_ts = av_rescale_q(seek_back_us, (AVRational){1, 1000000}, vst->time_base);
        int sret = av_seek_frame(ctx, v_idx, seek_ts, AVSEEK_FLAG_BACKWARD);
        if (sret < 0) {
            av_seek_frame(ctx, -1, seek_back_us, AVSEEK_FLAG_BACKWARD);
        }

        int scanned_v = 0;
        while (scanned_v < 20000) {
            int ret = av_read_frame(ctx, pkt);
            if (ret < 0) break;
            if (pkt->stream_index != v_idx) {
                av_packet_unref(pkt);
                continue;
            }
            scanned_v++;
            if (pkt->flags & AV_PKT_FLAG_KEY) {
                int64_t pts = (pkt->pts != AV_NOPTS_VALUE) ? pkt->pts : pkt->dts;
                if (pts != AV_NOPTS_VALUE) {
                    int64_t rel_us = av_rescale_q(pts, vst->time_base, (AVRational){1, 1000000}) - base_us;
                    if (rel_us < 0) rel_us = 0;
                    if (rel_us <= clamped) {
                        prev_us = rel_us;
                        have_prev = 1;
                    }
                    if (rel_us >= clamped) {
                        if (!have_next || rel_us < next_us) {
                            next_us = rel_us;
                            have_next = 1;
                        }
                        av_packet_unref(pkt);
                        break;
                    }
                }
            }
            av_packet_unref(pkt);
        }
        if (have_prev) break;
    }

    av_packet_free(&pkt);
    close_input_fd(&ctx, &avio);

    if (!have_prev) prev_us = 0;
    if (!have_next) next_us = (dur_us > 0) ? dur_us : prev_us;
    if (next_us < prev_us) next_us = prev_us;

    out_pair->prev_keyframe_us = prev_us;
    out_pair->next_keyframe_us = next_us;
    out_pair->is_exact = (llabs(clamped - prev_us) <= 250000LL || llabs(next_us - clamped) <= 250000LL) ? 1 : 0;
    return LLME_OK;
}

static void apply_primary_meta_overrides(
    AVStream *out_st,
    int32_t orig_stream_index,
    const LlmeTrackMetaOverride *overrides,
    int32_t override_count
) {
    if (!out_st || !overrides || override_count <= 0) return;
    for (int32_t i = 0; i < override_count; i++) {
        if (overrides[i].stream_index != orig_stream_index) continue;
        const LlmeTrackMetaOverride *ov = &overrides[i];
        if (ov->title != NULL) {
            if (ov->title[0] == '\0') {
                av_dict_set(&out_st->metadata, "title", NULL, 0);
            } else {
                av_dict_set(&out_st->metadata, "title", ov->title, 0);
            }
        }
        if (ov->language != NULL) {
            if (ov->language[0] == '\0') {
                av_dict_set(&out_st->metadata, "language", NULL, 0);
            } else {
                av_dict_set(&out_st->metadata, "language", ov->language, 0);
            }
        }
        if (ov->set_default == 1) {
            out_st->disposition |= AV_DISPOSITION_DEFAULT;
        } else if (ov->set_default == 0) {
            out_st->disposition &= ~AV_DISPOSITION_DEFAULT;
        }
        if (ov->set_forced == 1) {
            out_st->disposition |= AV_DISPOSITION_FORCED;
        } else if (ov->set_forced == 0) {
            out_st->disposition &= ~AV_DISPOSITION_FORCED;
        }
        break;
    }
}

static int write_header_with_meta_opts(AVFormatContext *out_ctx, int preserve_explicit_default) {
    AVDictionary *opts = NULL;
    if (preserve_explicit_default && out_ctx && out_ctx->oformat && out_ctx->oformat->name) {
        if (strstr(out_ctx->oformat->name, "matroska") != NULL ||
            strstr(out_ctx->oformat->name, "webm") != NULL) {
            av_dict_set(&opts, "default_mode", "passthrough", 0);
        }
    }
    int ret = avformat_write_header(out_ctx, &opts);
    av_dict_free(&opts);
    return ret;
}

int32_t llme_remux_range_fd(
    int32_t input_fd,
    const char *input_hint,
    int32_t output_fd,
    const char *output_format,
    const char *output_hint,
    const int32_t *keep_indices,
    int32_t keep_count,
    int64_t trim_start_us,
    int64_t trim_end_us,
    const LlmeTrackMetaOverride *meta_overrides,
    int32_t meta_override_count,
    const volatile int32_t *cancel_flag,
    LlmeProgressFn progress_cb,
    void *user_data,
    LlmeRemuxStats *out_stats,
    char *err_buf,
    size_t err_buf_len
) {
    if (trim_start_us < 0) trim_start_us = 0;
    if (trim_end_us < 0) trim_end_us = 0;
    if (trim_start_us > 0 && trim_end_us > 0 && trim_end_us <= trim_start_us) {
        copy_str(err_buf, err_buf_len, "End time must be greater than start time");
        return LLME_ERR_INVALID_ARG;
    }
    if (input_fd < 0 || output_fd < 0 || !keep_indices || keep_count <= 0) {
        copy_str(err_buf, err_buf_len, "Invalid remux arguments");
        return LLME_ERR_INVALID_ARG;
    }
    if (cancel_flag && *cancel_flag) {
        copy_str(err_buf, err_buf_len, "Cancelled before start");
        return LLME_ERR_CANCELLED;
    }

    g_last_av_err[0] = '\0';
    av_log_set_level(AV_LOG_ERROR);
    av_log_set_callback(llme_av_log_cb);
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

    out_ctx->avoid_negative_ts = AVFMT_AVOID_NEG_TS_MAKE_NON_NEGATIVE;

    int *stream_map = (int *)malloc(in_ctx->nb_streams * sizeof(int));
    uint8_t *tx3g_to_srt = (uint8_t *)calloc(in_ctx->nb_streams, 1);
    StreamTsState *ts_states = NULL;
    int out_idx = 0;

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
        out_st->avg_frame_rate = in_st->avg_frame_rate;
        out_st->r_frame_rate = in_st->r_frame_rate;
        out_st->sample_aspect_ratio = in_st->sample_aspect_ratio;
        out_st->disposition = in_st->disposition;
        av_dict_copy(&out_st->metadata, in_st->metadata, 0);
        apply_primary_meta_overrides(out_st, idx, meta_overrides, meta_override_count);
        stream_map[idx] = out_idx++;
    }

    av_dict_copy(&out_ctx->metadata, in_ctx->metadata, 0);

    int is_trimmed = (trim_start_us > 0 || trim_end_us > 0) ? 1 : 0;
    int64_t base_start_us = (in_ctx->start_time != AV_NOPTS_VALUE && in_ctx->start_time > 0) ? in_ctx->start_time : 0;
    int64_t abs_start_us = base_start_us + trim_start_us;
    int64_t abs_end_us = (trim_end_us > 0) ? (base_start_us + trim_end_us) : AV_NOPTS_VALUE;

    if (in_ctx->nb_chapters > 0 && keep_count > 1) {
        out_ctx->chapters = (AVChapter **)av_calloc(in_ctx->nb_chapters, sizeof(AVChapter *));
        if (out_ctx->chapters) {
            unsigned int ch_ok = 0;
            for (unsigned int ci = 0; ci < in_ctx->nb_chapters; ci++) {
                AVChapter *src = in_ctx->chapters[ci];
                if (!is_trimmed) {
                    AVChapter *dst = (AVChapter *)av_mallocz(sizeof(AVChapter));
                    if (!dst) break;
                    dst->id = src->id;
                    dst->time_base = src->time_base;
                    dst->start = src->start;
                    dst->end = src->end;
                    av_dict_copy(&dst->metadata, src->metadata, 0);
                    out_ctx->chapters[ch_ok++] = dst;
                } else {
                    int64_t cs_us = av_rescale_q(src->start, src->time_base, (AVRational){1, 1000000});
                    int64_t ce_us = av_rescale_q(src->end, src->time_base, (AVRational){1, 1000000});
                    if (ce_us <= abs_start_us) continue;
                    if (abs_end_us != AV_NOPTS_VALUE && cs_us >= abs_end_us) continue;
                    int64_t ns_us = (cs_us > abs_start_us) ? (cs_us - abs_start_us) : 0;
                    int64_t ne_us = (abs_end_us != AV_NOPTS_VALUE && ce_us > abs_end_us)
                        ? (abs_end_us - abs_start_us)
                        : (ce_us - abs_start_us);
                    if (ne_us <= ns_us) continue;
                    AVChapter *dst = (AVChapter *)av_mallocz(sizeof(AVChapter));
                    if (!dst) break;
                    dst->id = src->id;
                    dst->time_base = (AVRational){1, 1000000};
                    dst->start = ns_us;
                    dst->end = ne_us;
                    av_dict_copy(&dst->metadata, src->metadata, 0);
                    out_ctx->chapters[ch_ok++] = dst;
                }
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

    g_last_av_err[0] = '\0';
    ret = write_header_with_meta_opts(out_ctx, meta_override_count > 0);
    if (ret < 0) {
        set_av_err(err_buf, err_buf_len, "Container does not accept selected track(s)", ret);
        rc = (out_io.last_errno == ENOSPC) ? LLME_ERR_NO_SPACE : LLME_ERR_UNSUPPORTED;
        goto cleanup_out_avio;
    }

    ts_states = (StreamTsState *)calloc((size_t)out_idx, sizeof(StreamTsState));
    if (!ts_states) {
        copy_str(err_buf, err_buf_len, "Out of memory allocating stream timestamp state");
        rc = LLME_ERR_FFMPEG;
        goto cleanup_out_avio;
    }
    for (unsigned int i = 0; i < in_ctx->nb_streams; i++) {
        int m = stream_map[i];
        if (m < 0) continue;
        AVStream *in_st = in_ctx->streams[i];
        AVStream *out_st = out_ctx->streams[m];
        ts_states[m].is_video = (out_st->codecpar->codec_type == AVMEDIA_TYPE_VIDEO) ? 1 : 0;
        ts_states[m].is_subtitle = (out_st->codecpar->codec_type == AVMEDIA_TYPE_SUBTITLE) ? 1 : 0;
        ts_states[m].in_tb = in_st->time_base;
        ts_states[m].out_tb = out_st->time_base;
        ts_states[m].fps = (in_st->avg_frame_rate.num > 0 && in_st->avg_frame_rate.den > 0)
            ? in_st->avg_frame_rate : in_st->r_frame_rate;
        ts_states[m].last_dts = AV_NOPTS_VALUE;
    }

    AVPacket *pkt = av_packet_alloc();
    if (!pkt) {
        copy_str(err_buf, err_buf_len, "Out of memory allocating AVPacket");
        rc = LLME_ERR_FFMPEG;
        goto cleanup_out_avio;
    }

    int primary_vid_in = -1;
    int av_stream_count = 0;
    for (unsigned int i = 0; i < in_ctx->nb_streams; i++) {
        int m = stream_map[i];
        if (m < 0) continue;
        if (ts_states[m].is_video && primary_vid_in < 0) primary_vid_in = (int)i;
        if (!ts_states[m].is_subtitle) av_stream_count++;
    }

    uint8_t *stream_ended = (uint8_t *)calloc((size_t)(out_idx > 0 ? out_idx : 1), 1);
    if (!stream_ended) {
        av_packet_free(&pkt);
        copy_str(err_buf, err_buf_len, "Out of memory allocating trim state");
        rc = LLME_ERR_FFMPEG;
        goto cleanup_out_avio;
    }

    if (trim_start_us > 0) {
        int64_t seek_target_us = abs_start_us + 5000LL; /* +5ms guard so exact keyframe never rounds backward */
        int sret = -1;
        if (primary_vid_in >= 0) {
            AVStream *vst = in_ctx->streams[primary_vid_in];
            int64_t seek_ts = av_rescale_q(seek_target_us, (AVRational){1, 1000000}, vst->time_base);
            sret = av_seek_frame(in_ctx, primary_vid_in, seek_ts, AVSEEK_FLAG_BACKWARD);
        }
        if (sret < 0) {
            av_seek_frame(in_ctx, -1, seek_target_us, AVSEEK_FLAG_BACKWARD);
        }
    }

    int trim_started = (trim_start_us > 0) ? 0 : 1;
    int64_t cut_origin_us = is_trimmed ? abs_start_us : 0;

    ProgressTracker prog;
    memset(&prog, 0, sizeof(prog));
    if (is_trimmed) {
        int64_t file_end_us = base_start_us + ((in_ctx->duration > 0) ? in_ctx->duration : 0);
        int64_t eff_end_us = (abs_end_us != AV_NOPTS_VALUE) ? abs_end_us : file_end_us;
        prog.total_duration_us = (eff_end_us > abs_start_us) ? (eff_end_us - abs_start_us) : 0;
        prog.base_start_us = 0;
    } else {
        prog.total_duration_us = (in_ctx->duration > 0) ? in_ctx->duration : 0;
        prog.base_start_us = base_start_us;
    }
    prog.total_input_bytes = in_size;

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
            if (progress_cb && pkt->stream_index >= 0 && (unsigned int)pkt->stream_index < in_ctx->nb_streams) {
                int64_t sk_ts = (pkt->dts != AV_NOPTS_VALUE) ? pkt->dts : pkt->pts;
                int64_t sk_us = (sk_ts != AV_NOPTS_VALUE)
                    ? av_rescale_q(sk_ts, in_ctx->streams[pkt->stream_index]->time_base, (AVRational){1, 1000000})
                    : AV_NOPTS_VALUE;
                if (is_trimmed && sk_us != AV_NOPTS_VALUE) {
                    sk_us -= cut_origin_us;
                    if (sk_us < 0) sk_us = 0;
                }
                maybe_emit_progress(
                    &prog, sk_us, in_io.bytes_transferred, out_io.bytes_transferred,
                    packets_copied, progress_cb, user_data, 0
                );
            }
            av_packet_unref(pkt);
            continue;
        }

        AVStream *in_st = in_ctx->streams[pkt->stream_index];
        AVStream *out_st = out_ctx->streams[mapped];
        StreamTsState *ts = &ts_states[mapped];

        if (is_trimmed) {
            int64_t check_ts = (pkt->pts != AV_NOPTS_VALUE) ? pkt->pts : pkt->dts;
            int64_t pkt_us = (check_ts != AV_NOPTS_VALUE)
                ? av_rescale_q(check_ts, in_st->time_base, (AVRational){1, 1000000})
                : AV_NOPTS_VALUE;

            if (!trim_started) {
                if (primary_vid_in >= 0) {
                    if (pkt->stream_index == primary_vid_in && (pkt->flags & AV_PKT_FLAG_KEY) &&
                        (pkt_us == AV_NOPTS_VALUE || pkt_us >= abs_start_us - 250000LL)) {
                        trim_started = 1;
                        if (pkt_us != AV_NOPTS_VALUE) {
                            cut_origin_us = pkt_us;
                            if (abs_end_us != AV_NOPTS_VALUE && abs_end_us > cut_origin_us) {
                                prog.total_duration_us = abs_end_us - cut_origin_us;
                            } else if (in_ctx->duration > 0) {
                                int64_t fend = base_start_us + in_ctx->duration;
                                if (fend > cut_origin_us) prog.total_duration_us = fend - cut_origin_us;
                            }
                        }
                    } else {
                        av_packet_unref(pkt);
                        continue;
                    }
                } else {
                    if (pkt_us != AV_NOPTS_VALUE && pkt_us < abs_start_us) {
                        av_packet_unref(pkt);
                        continue;
                    }
                    trim_started = 1;
                    if (pkt_us != AV_NOPTS_VALUE) {
                        cut_origin_us = pkt_us;
                        if (abs_end_us != AV_NOPTS_VALUE && abs_end_us > cut_origin_us) {
                            prog.total_duration_us = abs_end_us - cut_origin_us;
                        }
                    }
                }
            } else {
                if (!ts->is_video && pkt_us != AV_NOPTS_VALUE && pkt_us < cut_origin_us - 20000LL) {
                    av_packet_unref(pkt);
                    continue;
                }
            }

            if (abs_end_us != AV_NOPTS_VALUE && pkt_us != AV_NOPTS_VALUE) {
                if (pkt_us >= abs_end_us) {
                    stream_ended[mapped] = 1;
                    av_packet_unref(pkt);
                    int all_done = 1;
                    for (int m = 0; m < out_idx; m++) {
                        if (av_stream_count > 0 && ts_states[m].is_subtitle) continue;
                        if (!stream_ended[m]) {
                            all_done = 0;
                            break;
                        }
                    }
                    if (all_done || pkt_us >= abs_end_us + 2000000LL) {
                        rc = LLME_OK;
                        break;
                    }
                    continue;
                }
                if (ts->is_subtitle && pkt->duration > 0) {
                    int64_t pdur_us = av_rescale_q(pkt->duration, in_st->time_base, (AVRational){1, 1000000});
                    if (pkt_us + pdur_us > abs_end_us) {
                        int64_t ndur_us = abs_end_us - pkt_us;
                        pkt->duration = av_rescale_q(ndur_us > 0 ? ndur_us : 0, (AVRational){1, 1000000}, in_st->time_base);
                    }
                }
            }

            if (cut_origin_us != 0) {
                int64_t shift_in = av_rescale_q(cut_origin_us, (AVRational){1, 1000000}, in_st->time_base);
                if (pkt->pts != AV_NOPTS_VALUE) pkt->pts -= shift_in;
                if (pkt->dts != AV_NOPTS_VALUE) pkt->dts -= shift_in;
            }
        }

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

        if (ts->is_video) {
            AVPacket *queued = av_packet_alloc();
            if (!queued) {
                av_packet_unref(pkt);
                copy_str(err_buf, err_buf_len, "Out of memory queuing video packet");
                rc = LLME_ERR_FFMPEG;
                break;
            }
            av_packet_move_ref(queued, pkt);

            if (ts->mode_decided && ts->use_pts_pool) {
                int64_t pval = (queued->pts != AV_NOPTS_VALUE) ? queued->pts :
                               (queued->dts != AV_NOPTS_VALUE ? queued->dts :
                                (ts->has_last_dts ? ts->last_dts + ts->frame_dur : 0));
                pts_pool_insert(ts, pval);
            }

            ts->q[ts->q_len] = queued;
            ts->q_raw_pts[ts->q_len] = raw_pts;
            ts->q_len++;

            if (ts->q_len >= LLME_REORDER_CAP) {
                if (!ts->mode_decided) decide_video_ts_mode(ts);
                rc = pop_and_write_one_video(
                    out_ctx, ts, &prog, in_io.bytes_transferred, &out_io,
                    cancel_flag, progress_cb, user_data, &packets_copied, err_buf, err_buf_len
                );
                if (rc != LLME_OK) break;
            }
        } else {
            rc = write_packet_guarded(
                out_ctx, ts, pkt, &prog, in_io.bytes_transferred, &out_io,
                cancel_flag, progress_cb, user_data, &packets_copied, err_buf, err_buf_len
            );
            av_packet_unref(pkt);
            if (rc != LLME_OK) break;
        }
    }

    av_packet_free(&pkt);
    free(stream_ended);

    /* Flush buffered video packets cleanly at EOF */
    if (rc == LLME_OK) {
        for (int m = 0; m < out_idx && rc == LLME_OK; m++) {
            StreamTsState *ts = &ts_states[m];
            if (!ts->is_video || ts->q_len == 0) continue;
            if (!ts->mode_decided) decide_video_ts_mode(ts);
            while (ts->q_len > 0 && rc == LLME_OK) {
                if (cancel_flag && *cancel_flag) {
                    copy_str(err_buf, err_buf_len, "Operation cancelled by user");
                    rc = LLME_ERR_CANCELLED;
                    break;
                }
                rc = pop_and_write_one_video(
                    out_ctx, ts, &prog, in_io.bytes_transferred, &out_io,
                    cancel_flag, progress_cb, user_data, &packets_copied, err_buf, err_buf_len
                );
            }
        }
    }

    if (rc == LLME_OK) {
        g_last_av_err[0] = '\0';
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
    if (ts_states) {
        for (int m = 0; m < out_idx; m++) {
            for (int q = 0; q < ts_states[m].q_len; q++) {
                av_packet_free(&ts_states[m].q[q]);
            }
        }
        free(ts_states);
    }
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


typedef struct {
    int64_t delay_ms;
    double ts_scale;
    int64_t clamp_duration_us;
    uint8_t is_external;
    uint8_t tx3g_to_srt;
} MuxStreamCfg;

typedef struct {
    AVFormatContext *ctx;
    AVIOContext *avio;
    FdIoCtx io;
    int64_t file_size;
    int *stream_map;
    uint8_t *stream_clamped;
    int active_tracks;
    int clamped_tracks;
    AVPacket *peek_pkt;
    int64_t peek_raw_pts;
    int64_t peek_dts_us;
    int has_peek;
    int eof;
} MuxInputSource;

static uint64_t sum_source_read_bytes(const MuxInputSource *sources, int32_t num_sources) {
    uint64_t sum = 0;
    for (int32_t i = 0; i < num_sources; i++) sum += sources[i].io.bytes_transferred;
    return sum;
}

static int64_t llme_round_i64(double x) {
    return (x >= 0.0) ? (int64_t)(x + 0.5) : (int64_t)(x - 0.5);
}

static int llme_scale_active(double s) {
    if (s <= 0.0) return 0;
    double d = s - 1.0;
    if (d < 0.0) d = -d;
    return d > 1e-6;
}

static int32_t mux_fill_peek(
    MuxInputSource *src,
    AVFormatContext *out_ctx,
    const StreamTsState *ts_states,
    const MuxStreamCfg *stream_cfgs,
    const volatile int32_t *cancel_flag,
    char *err_buf,
    size_t err_buf_len
) {
    if (src->eof || src->has_peek) return LLME_OK;

    while (1) {
        if (cancel_flag && *cancel_flag) {
            copy_str(err_buf, err_buf_len, "Operation cancelled by user");
            return LLME_ERR_CANCELLED;
        }

        av_packet_unref(src->peek_pkt);
        int ret = av_read_frame(src->ctx, src->peek_pkt);
        if (ret == AVERROR_EOF) {
            src->eof = 1;
            return LLME_OK;
        }
        if (ret < 0) {
            if (cancel_flag && *cancel_flag) {
                copy_str(err_buf, err_buf_len, "Operation cancelled by user");
                return LLME_ERR_CANCELLED;
            }
            set_av_err(err_buf, err_buf_len, "Read error during stream copy", ret);
            return LLME_ERR_IO;
        }

        int in_idx = src->peek_pkt->stream_index;
        int mapped = (in_idx >= 0 && (unsigned int)in_idx < src->ctx->nb_streams)
            ? src->stream_map[in_idx] : -1;
        if (mapped < 0) {
            continue;
        }

        AVStream *in_st = src->ctx->streams[in_idx];
        AVStream *out_st = out_ctx->streams[mapped];
        const StreamTsState *ts = &ts_states[mapped];
        const MuxStreamCfg *cfg = &stream_cfgs[mapped];
        AVPacket *pkt = src->peek_pkt;

        if (cfg->tx3g_to_srt && pkt->size >= 2) {
            int txt_len = ((int)pkt->data[0] << 8) | (int)pkt->data[1];
            if (txt_len > pkt->size - 2) txt_len = pkt->size - 2;
            memmove(pkt->data, pkt->data + 2, (size_t)txt_len);
            pkt->size = txt_len;
        }

        int64_t raw_pts = (pkt->pts != AV_NOPTS_VALUE) ? pkt->pts : pkt->dts;
        av_packet_rescale_ts(pkt, in_st->time_base, out_st->time_base);
        pkt->pos = -1;
        pkt->stream_index = mapped;

        if (cfg->is_external) {
            if (pkt->pts == AV_NOPTS_VALUE && pkt->dts != AV_NOPTS_VALUE) {
                pkt->pts = pkt->dts;
            } else if (pkt->dts == AV_NOPTS_VALUE && pkt->pts != AV_NOPTS_VALUE) {
                pkt->dts = pkt->pts;
            }

            if (llme_scale_active(cfg->ts_scale)) {
                if (pkt->pts != AV_NOPTS_VALUE) {
                    pkt->pts = llme_round_i64((double)pkt->pts * cfg->ts_scale);
                }
                if (pkt->dts != AV_NOPTS_VALUE) {
                    pkt->dts = llme_round_i64((double)pkt->dts * cfg->ts_scale);
                }
                if (pkt->duration > 0) {
                    pkt->duration = llme_round_i64((double)pkt->duration * cfg->ts_scale);
                    if (pkt->duration < 1) pkt->duration = 1;
                }
            }

            if (cfg->delay_ms != 0) {
                int64_t delta = av_rescale_q(cfg->delay_ms, (AVRational){1, 1000}, out_st->time_base);
                if (pkt->pts != AV_NOPTS_VALUE) pkt->pts += delta;
                if (pkt->dts != AV_NOPTS_VALUE) pkt->dts += delta;
            }

            if (cfg->delay_ms < 0) {
                int64_t ref_ts = (pkt->pts != AV_NOPTS_VALUE) ? pkt->pts : pkt->dts;
                if (ref_ts != AV_NOPTS_VALUE && ref_ts < 0) {
                    if (ts->is_subtitle && pkt->duration > 0 && (ref_ts + pkt->duration) > 0) {
                        pkt->duration = ref_ts + pkt->duration;
                        pkt->pts = 0;
                        pkt->dts = 0;
                    } else {
                        continue;
                    }
                }
            }

            if (cfg->clamp_duration_us > 0) {
                int64_t ref_ts = (pkt->pts != AV_NOPTS_VALUE) ? pkt->pts : pkt->dts;
                if (ref_ts != AV_NOPTS_VALUE) {
                    int64_t t_us = av_rescale_q(ref_ts, out_st->time_base, (AVRational){1, 1000000});
                    if (t_us >= cfg->clamp_duration_us) {
                        if (src->stream_clamped && !src->stream_clamped[in_idx]) {
                            src->stream_clamped[in_idx] = 1;
                            src->clamped_tracks++;
                        }
                        if (src->active_tracks > 0 && src->clamped_tracks >= src->active_tracks) {
                            av_packet_unref(src->peek_pkt);
                            src->eof = 1;
                            return LLME_OK;
                        }
                        continue;
                    }
                    if (ts->is_subtitle && pkt->duration > 0) {
                        int64_t end_us = av_rescale_q(ref_ts + pkt->duration, out_st->time_base, (AVRational){1, 1000000});
                        if (end_us > cfg->clamp_duration_us) {
                            int64_t rem_us = cfg->clamp_duration_us - t_us;
                            pkt->duration = av_rescale_q(rem_us, (AVRational){1, 1000000}, out_st->time_base);
                            if (pkt->duration < 1) pkt->duration = 1;
                        }
                    }
                }
            }
        }

        int64_t order_ts = (pkt->dts != AV_NOPTS_VALUE) ? pkt->dts : pkt->pts;
        src->peek_raw_pts = raw_pts;
        src->peek_dts_us = (order_ts != AV_NOPTS_VALUE)
            ? av_rescale_q(order_ts, out_st->time_base, (AVRational){1, 1000000})
            : 0;
        src->has_peek = 1;
        return LLME_OK;
    }
}

int32_t llme_mux_fds(
    int32_t primary_fd,
    const char *primary_hint,
    const int32_t *keep_indices,
    int32_t keep_count,
    const LlmeTrackMetaOverride *primary_overrides,
    int32_t primary_override_count,
    const LlmeExternalInputSpec *ext_inputs,
    int32_t ext_input_count,
    int32_t output_fd,
    const char *output_format,
    const char *output_hint,
    const volatile int32_t *cancel_flag,
    LlmeProgressFn progress_cb,
    void *user_data,
    LlmeRemuxStats *out_stats,
    char *err_buf,
    size_t err_buf_len
) {
    if (primary_fd < 0 || output_fd < 0 || keep_count < 0 || ext_input_count < 0) {
        copy_str(err_buf, err_buf_len, "Invalid mux arguments");
        return LLME_ERR_INVALID_ARG;
    }
    int32_t total_ext_tracks = 0;
    for (int32_t e = 0; e < ext_input_count; e++) {
        if (!ext_inputs || ext_inputs[e].fd < 0 || ext_inputs[e].track_count <= 0 || !ext_inputs[e].tracks) {
            copy_str(err_buf, err_buf_len, "Invalid external track input");
            return LLME_ERR_INVALID_ARG;
        }
        total_ext_tracks += ext_inputs[e].track_count;
    }
    if (keep_count == 0 && total_ext_tracks == 0) {
        copy_str(err_buf, err_buf_len, "At least one track must be selected");
        return LLME_ERR_INVALID_ARG;
    }
    if (keep_count > 0 && !keep_indices) {
        copy_str(err_buf, err_buf_len, "Missing primary track indices");
        return LLME_ERR_INVALID_ARG;
    }
    if (cancel_flag && *cancel_flag) {
        copy_str(err_buf, err_buf_len, "Cancelled before start");
        return LLME_ERR_CANCELLED;
    }

    g_last_av_err[0] = '\0';
    av_log_set_level(AV_LOG_ERROR);
    av_log_set_callback(llme_av_log_cb);
    if (out_stats) memset(out_stats, 0, sizeof(*out_stats));

    int32_t num_sources = 1 + ext_input_count;
    MuxInputSource *sources = (MuxInputSource *)calloc((size_t)num_sources, sizeof(MuxInputSource));
    AVFormatContext *out_ctx = NULL;
    AVIOContext *out_avio = NULL;
    StreamTsState *ts_states = NULL;
    MuxStreamCfg *stream_cfgs = NULL;
    int out_idx = 0;
    int32_t rc = LLME_OK;

    if (!sources) {
        copy_str(err_buf, err_buf_len, "Out of memory");
        return LLME_ERR_FFMPEG;
    }

    /* 1. Open primary and all external FDs */
    rc = open_input_fd(
        primary_fd, primary_hint, cancel_flag,
        &sources[0].ctx, &sources[0].avio, &sources[0].io, err_buf, err_buf_len
    );
    if (rc != LLME_OK) goto cleanup;

    struct stat st_stat;
    sources[0].file_size = (fstat(primary_fd, &st_stat) == 0 && st_stat.st_size > 0) ? (int64_t)st_stat.st_size : 0;

    for (int32_t e = 0; e < ext_input_count; e++) {
        MuxInputSource *s = &sources[1 + e];
        rc = open_input_fd(
            ext_inputs[e].fd, ext_inputs[e].filename_hint, cancel_flag,
            &s->ctx, &s->avio, &s->io, err_buf, err_buf_len
        );
        if (rc != LLME_OK) goto cleanup;
        s->file_size = (fstat(ext_inputs[e].fd, &st_stat) == 0 && st_stat.st_size > 0) ? (int64_t)st_stat.st_size : 0;
    }

    /* 2. Allocate output context */
    int ret = avformat_alloc_output_context2(&out_ctx, NULL, output_format, output_hint);
    if (ret < 0 || !out_ctx) {
        set_av_err(err_buf, err_buf_len, "Unsupported output container", ret);
        rc = LLME_ERR_UNSUPPORTED;
        goto cleanup;
    }
    out_ctx->avoid_negative_ts = AVFMT_AVOID_NEG_TS_MAKE_NON_NEGATIVE;

    int max_out_streams = keep_count + total_ext_tracks;
    stream_cfgs = (MuxStreamCfg *)calloc((size_t)max_out_streams, sizeof(MuxStreamCfg));
    if (!stream_cfgs) {
        copy_str(err_buf, err_buf_len, "Out of memory");
        rc = LLME_ERR_FFMPEG;
        goto cleanup;
    }

    for (int32_t s = 0; s < num_sources; s++) {
        unsigned int nb = sources[s].ctx->nb_streams;
        sources[s].stream_map = (int *)malloc((nb > 0 ? nb : 1) * sizeof(int));
        sources[s].stream_clamped = (uint8_t *)calloc((nb > 0 ? nb : 1), 1);
        sources[s].peek_pkt = av_packet_alloc();
        if (!sources[s].stream_map || !sources[s].stream_clamped || !sources[s].peek_pkt) {
            copy_str(err_buf, err_buf_len, "Out of memory allocating stream map");
            rc = LLME_ERR_FFMPEG;
            goto cleanup;
        }
        for (unsigned int i = 0; i < nb; i++) sources[s].stream_map[i] = -1;
    }

    int is_srt_out = out_ctx->oformat && out_ctx->oformat->name && strcmp(out_ctx->oformat->name, "srt") == 0;

    /* 3. Add primary kept streams */
    for (int32_t k = 0; k < keep_count; k++) {
        int32_t idx = keep_indices[k];
        if (idx < 0 || (unsigned int)idx >= sources[0].ctx->nb_streams) {
            copy_str(err_buf, err_buf_len, "Requested track index out of range");
            rc = LLME_ERR_INVALID_ARG;
            goto cleanup;
        }
        if (sources[0].stream_map[idx] >= 0) continue;

        AVStream *in_st = sources[0].ctx->streams[idx];
        AVStream *out_st = avformat_new_stream(out_ctx, NULL);
        if (!out_st) {
            copy_str(err_buf, err_buf_len, "Failed to allocate output stream");
            rc = LLME_ERR_FFMPEG;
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
            stream_cfgs[out_idx].tx3g_to_srt = 1;
        }
        out_st->time_base = in_st->time_base;
        out_st->avg_frame_rate = in_st->avg_frame_rate;
        out_st->r_frame_rate = in_st->r_frame_rate;
        out_st->sample_aspect_ratio = in_st->sample_aspect_ratio;
        out_st->disposition = in_st->disposition;
        av_dict_copy(&out_st->metadata, in_st->metadata, 0);
        apply_primary_meta_overrides(out_st, idx, primary_overrides, primary_override_count);
        stream_cfgs[out_idx].ts_scale = 1.0;
        sources[0].stream_map[idx] = out_idx++;
    }

    /* 4. Add external streams */
    for (int32_t e = 0; e < ext_input_count; e++) {
        MuxInputSource *src = &sources[1 + e];
        const LlmeExternalInputSpec *in_spec = &ext_inputs[e];
        for (int32_t t = 0; t < in_spec->track_count; t++) {
            const LlmeExternalTrackSpec *tspec = &in_spec->tracks[t];
            int32_t idx = tspec->stream_index;
            if (idx < 0 || (unsigned int)idx >= src->ctx->nb_streams) {
                copy_str(err_buf, err_buf_len, "External track index out of range");
                rc = LLME_ERR_INVALID_ARG;
                goto cleanup;
            }
            if (src->stream_map[idx] >= 0) continue;

            AVStream *in_st = src->ctx->streams[idx];
            AVStream *out_st = avformat_new_stream(out_ctx, NULL);
            if (!out_st) {
                copy_str(err_buf, err_buf_len, "Failed to allocate external output stream");
                rc = LLME_ERR_FFMPEG;
                goto cleanup;
            }
            ret = avcodec_parameters_copy(out_st->codecpar, in_st->codecpar);
            if (ret < 0) {
                set_av_err(err_buf, err_buf_len, "Failed to copy external stream parameters", ret);
                rc = LLME_ERR_FFMPEG;
                goto cleanup;
            }
            out_st->codecpar->codec_tag = 0;
            if (is_srt_out && in_st->codecpar->codec_id == AV_CODEC_ID_MOV_TEXT) {
                out_st->codecpar->codec_id = AV_CODEC_ID_SUBRIP;
                stream_cfgs[out_idx].tx3g_to_srt = 1;
            }
            out_st->time_base = in_st->time_base;
            out_st->avg_frame_rate = in_st->avg_frame_rate;
            out_st->r_frame_rate = in_st->r_frame_rate;
            out_st->sample_aspect_ratio = in_st->sample_aspect_ratio;
            out_st->disposition = in_st->disposition;

            if (tspec->set_default == 1) {
                out_st->disposition |= AV_DISPOSITION_DEFAULT;
            } else if (tspec->set_default == 0) {
                out_st->disposition &= ~AV_DISPOSITION_DEFAULT;
            }
            if (tspec->set_forced == 1) {
                out_st->disposition |= AV_DISPOSITION_FORCED;
            } else if (tspec->set_forced == 0) {
                out_st->disposition &= ~AV_DISPOSITION_FORCED;
            }

            av_dict_copy(&out_st->metadata, in_st->metadata, 0);
            if (tspec->title && tspec->title[0] != '\0') {
                av_dict_set(&out_st->metadata, "title", tspec->title, 0);
            }
            if (tspec->language && tspec->language[0] != '\0') {
                av_dict_set(&out_st->metadata, "language", tspec->language, 0);
            }

            stream_cfgs[out_idx].is_external = 1;
            stream_cfgs[out_idx].delay_ms = tspec->delay_ms;
            stream_cfgs[out_idx].ts_scale = (tspec->ts_scale > 0.0) ? tspec->ts_scale : 1.0;
            stream_cfgs[out_idx].clamp_duration_us = tspec->clamp_duration_us;
            src->stream_map[idx] = out_idx++;
            src->active_tracks++;
        }
    }

    /* Copy primary metadata & chapters */
    av_dict_copy(&out_ctx->metadata, sources[0].ctx->metadata, 0);
    if (sources[0].ctx->nb_chapters > 0 && out_idx > 1) {
        out_ctx->chapters = (AVChapter **)av_calloc(sources[0].ctx->nb_chapters, sizeof(AVChapter *));
        if (out_ctx->chapters) {
            unsigned int ch_ok = 0;
            for (unsigned int c = 0; c < sources[0].ctx->nb_chapters; c++) {
                AVChapter *src_ch = sources[0].ctx->chapters[c];
                AVChapter *dst_ch = (AVChapter *)av_mallocz(sizeof(AVChapter));
                if (!dst_ch) break;
                dst_ch->id = src_ch->id;
                dst_ch->time_base = src_ch->time_base;
                dst_ch->start = src_ch->start;
                dst_ch->end = src_ch->end;
                av_dict_copy(&dst_ch->metadata, src_ch->metadata, 0);
                out_ctx->chapters[ch_ok++] = dst_ch;
            }
            out_ctx->nb_chapters = ch_ok;
        }
    }

    /* 5. Open output AVIOContext */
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
    out_avio = out_buf ? avio_alloc_context(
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

    g_last_av_err[0] = '\0';
    ret = write_header_with_meta_opts(out_ctx, primary_override_count > 0 || ext_input_count > 0);
    if (ret < 0) {
        set_av_err(err_buf, err_buf_len, "Container does not accept selected track(s)", ret);
        rc = (out_io.last_errno == ENOSPC) ? LLME_ERR_NO_SPACE : LLME_ERR_UNSUPPORTED;
        goto cleanup_out_avio;
    }

    /* 6. Initialize StreamTsState for all output streams */
    ts_states = (StreamTsState *)calloc((size_t)out_idx, sizeof(StreamTsState));
    if (!ts_states) {
        copy_str(err_buf, err_buf_len, "Out of memory allocating stream timestamp state");
        rc = LLME_ERR_FFMPEG;
        goto cleanup_out_avio;
    }
    for (int32_t s = 0; s < num_sources; s++) {
        for (unsigned int i = 0; i < sources[s].ctx->nb_streams; i++) {
            int m = sources[s].stream_map[i];
            if (m < 0) continue;
            AVStream *in_st = sources[s].ctx->streams[i];
            AVStream *out_st = out_ctx->streams[m];
            ts_states[m].is_video = (out_st->codecpar->codec_type == AVMEDIA_TYPE_VIDEO) ? 1 : 0;
            ts_states[m].is_subtitle = (out_st->codecpar->codec_type == AVMEDIA_TYPE_SUBTITLE) ? 1 : 0;
            ts_states[m].in_tb = in_st->time_base;
            ts_states[m].out_tb = out_st->time_base;
            ts_states[m].fps = (in_st->avg_frame_rate.num > 0 && in_st->avg_frame_rate.den > 0)
                ? in_st->avg_frame_rate : in_st->r_frame_rate;
            ts_states[m].last_dts = AV_NOPTS_VALUE;
        }
    }

    /* Prime peek packets from all input sources */
    for (int32_t s = 0; s < num_sources && rc == LLME_OK; s++) {
        rc = mux_fill_peek(&sources[s], out_ctx, ts_states, stream_cfgs, cancel_flag, err_buf, err_buf_len);
    }

    /* 7. Chronological multi-source interleaved copy loop */
    ProgressTracker prog;
    memset(&prog, 0, sizeof(prog));
    int64_t max_dur = (keep_count > 0 && sources[0].ctx->duration > 0) ? sources[0].ctx->duration : 0;
    for (int32_t e = 0; e < ext_input_count; e++) {
        int64_t edur = sources[1 + e].ctx->duration;
        if (edur <= 0) continue;
        int all_clamped = 1;
        for (int32_t t = 0; t < ext_inputs[e].track_count; t++) {
            if (ext_inputs[e].tracks[t].clamp_duration_us <= 0) {
                all_clamped = 0;
                break;
            }
        }
        if (!all_clamped && edur > max_dur) max_dur = edur;
    }
    prog.total_duration_us = max_dur;
    prog.base_start_us = (keep_count > 0 && sources[0].ctx->start_time != AV_NOPTS_VALUE && sources[0].ctx->start_time > 0)
        ? sources[0].ctx->start_time : 0;
    for (int32_t s = 0; s < num_sources; s++) prog.total_input_bytes += sources[s].file_size;

    uint64_t packets_copied = 0;
    while (rc == LLME_OK) {
        if (cancel_flag && *cancel_flag) {
            copy_str(err_buf, err_buf_len, "Operation cancelled by user");
            rc = LLME_ERR_CANCELLED;
            break;
        }

        int best_s = -1;
        int64_t best_ts = 0;
        for (int32_t s = 0; s < num_sources; s++) {
            if (sources[s].has_peek) {
                if (best_s < 0 || sources[s].peek_dts_us < best_ts) {
                    best_s = s;
                    best_ts = sources[s].peek_dts_us;
                }
            }
        }
        if (best_s < 0) break;

        MuxInputSource *src = &sources[best_s];
        AVPacket *pkt = src->peek_pkt;
        int64_t raw_pts = src->peek_raw_pts;
        int mapped = pkt->stream_index;
        StreamTsState *ts = &ts_states[mapped];

        if (ts->is_video) {
            AVPacket *queued = av_packet_alloc();
            if (!queued) {
                copy_str(err_buf, err_buf_len, "Out of memory queuing video packet");
                rc = LLME_ERR_FFMPEG;
                break;
            }
            av_packet_move_ref(queued, pkt);
            src->has_peek = 0;

            if (ts->mode_decided && ts->use_pts_pool) {
                int64_t pval = (queued->pts != AV_NOPTS_VALUE) ? queued->pts :
                               (queued->dts != AV_NOPTS_VALUE ? queued->dts :
                                (ts->has_last_dts ? ts->last_dts + ts->frame_dur : 0));
                pts_pool_insert(ts, pval);
            }

            ts->q[ts->q_len] = queued;
            ts->q_raw_pts[ts->q_len] = raw_pts;
            ts->q_len++;

            if (ts->q_len >= LLME_REORDER_CAP) {
                if (!ts->mode_decided) decide_video_ts_mode(ts);
                rc = pop_and_write_one_video(
                    out_ctx, ts, &prog, sum_source_read_bytes(sources, num_sources), &out_io,
                    cancel_flag, progress_cb, user_data, &packets_copied, err_buf, err_buf_len
                );
                if (rc != LLME_OK) break;
            }
        } else {
            rc = write_packet_guarded(
                out_ctx, ts, pkt, &prog, sum_source_read_bytes(sources, num_sources), &out_io,
                cancel_flag, progress_cb, user_data, &packets_copied, err_buf, err_buf_len
            );
            av_packet_unref(pkt);
            src->has_peek = 0;
            if (rc != LLME_OK) break;
        }

        rc = mux_fill_peek(src, out_ctx, ts_states, stream_cfgs, cancel_flag, err_buf, err_buf_len);
    }

    /* Flush buffered video packets */
    if (rc == LLME_OK) {
        for (int m = 0; m < out_idx && rc == LLME_OK; m++) {
            StreamTsState *ts = &ts_states[m];
            if (!ts->is_video || ts->q_len == 0) continue;
            if (!ts->mode_decided) decide_video_ts_mode(ts);
            while (ts->q_len > 0 && rc == LLME_OK) {
                if (cancel_flag && *cancel_flag) {
                    copy_str(err_buf, err_buf_len, "Operation cancelled by user");
                    rc = LLME_ERR_CANCELLED;
                    break;
                }
                rc = pop_and_write_one_video(
                    out_ctx, ts, &prog, sum_source_read_bytes(sources, num_sources), &out_io,
                    cancel_flag, progress_cb, user_data, &packets_copied, err_buf, err_buf_len
                );
            }
        }
    }

    if (rc == LLME_OK) {
        g_last_av_err[0] = '\0';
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
    if (ts_states) {
        for (int m = 0; m < out_idx; m++) {
            for (int q = 0; q < ts_states[m].q_len; q++) {
                av_packet_free(&ts_states[m].q[q]);
            }
        }
        free(ts_states);
    }
    if (out_ctx) {
        avformat_free_context(out_ctx);
        out_ctx = NULL;
    }
    if (out_avio) {
        av_freep(&out_avio->buffer);
        avio_context_free(&out_avio);
    }

cleanup:
    if (out_ctx) avformat_free_context(out_ctx);
    free(stream_cfgs);
    if (sources) {
        for (int32_t s = 0; s < num_sources; s++) {
            free(sources[s].stream_map);
            free(sources[s].stream_clamped);
            if (sources[s].peek_pkt) av_packet_free(&sources[s].peek_pkt);
            if (sources[s].ctx || sources[s].avio) {
                close_input_fd(&sources[s].ctx, &sources[s].avio);
            }
        }
        free(sources);
    }
    return rc;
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
    return llme_remux_range_fd(
        input_fd, input_hint, output_fd, output_format, output_hint,
        keep_indices, keep_count, 0, 0, NULL, 0,
        cancel_flag, progress_cb, user_data, out_stats, err_buf, err_buf_len
    );
}

static void derive_chapter_title(const char *chapter_title, const char *filename_hint, int32_t index, char *dst, size_t dst_len) {
    if (chapter_title && chapter_title[0] != '\0') {
        copy_str(dst, dst_len, chapter_title);
        return;
    }
    if (filename_hint && filename_hint[0] != '\0') {
        const char *base = filename_hint;
        for (const char *p = filename_hint; *p; p++) {
            if (*p == '/' || *p == '\\') base = p + 1;
        }
        const char *dot = strrchr(base, '.');
        size_t len = (dot && dot > base) ? (size_t)(dot - base) : strlen(base);
        if (len > 0) {
            if (len >= dst_len) len = dst_len - 1;
            memcpy(dst, base, len);
            dst[len] = '\0';
            return;
        }
    }
    snprintf(dst, dst_len, "Part %d", index + 1);
}

static int is_mergeable_stream(const AVStream *st) {
    if (!st || !st->codecpar) return 0;
    if (st->disposition & AV_DISPOSITION_ATTACHED_PIC) return 0;
    enum AVMediaType t = st->codecpar->codec_type;
    return (t == AVMEDIA_TYPE_VIDEO || t == AVMEDIA_TYPE_AUDIO || t == AVMEDIA_TYPE_SUBTITLE) ? 1 : 0;
}

int32_t llme_merge_fds(
    const LlmeMergeInputSpec *inputs,
    int32_t input_count,
    int32_t output_fd,
    const char *output_format,
    const char *output_hint,
    int32_t create_chapters,
    const volatile int32_t *cancel_flag,
    LlmeProgressFn progress_cb,
    void *user_data,
    LlmeRemuxStats *out_stats,
    char *err_buf,
    size_t err_buf_len
) {
    if (!inputs || input_count < 2 || output_fd < 0) {
        copy_str(err_buf, err_buf_len, "At least 2 valid clips and an output file are required");
        return LLME_ERR_INVALID_ARG;
    }
    for (int32_t i = 0; i < input_count; i++) {
        if (inputs[i].fd < 0) {
            copy_str(err_buf, err_buf_len, "Negative input file descriptor in merge list");
            return LLME_ERR_INVALID_ARG;
        }
    }
    if (cancel_flag && *cancel_flag) {
        copy_str(err_buf, err_buf_len, "Cancelled before start");
        return LLME_ERR_CANCELLED;
    }

    g_last_av_err[0] = '\0';
    av_log_set_level(AV_LOG_ERROR);
    av_log_set_callback(llme_av_log_cb);
    if (out_stats) memset(out_stats, 0, sizeof(*out_stats));

    int32_t rc = LLME_OK;
    AVFormatContext *out_ctx = NULL;
    AVIOContext *out_avio = NULL;
    StreamTsState *ts_states = NULL;
    AVPacket *pkt = NULL;

    int64_t *clip_durs_us = (int64_t *)calloc((size_t)input_count, sizeof(int64_t));
    enum AVMediaType *out_kinds = NULL;
    int *out_kind_ord = NULL;
    enum AVCodecID *out_codec_ids = NULL;
    int out_idx = 0;
    int64_t total_duration_us = 0;
    int64_t total_input_bytes = 0;

    if (!clip_durs_us) {
        copy_str(err_buf, err_buf_len, "Out of memory allocating merge state");
        return LLME_ERR_FFMPEG;
    }

    int ret = avformat_alloc_output_context2(&out_ctx, NULL, output_format, output_hint);
    if (ret < 0 || !out_ctx) {
        free(clip_durs_us);
        set_av_err(err_buf, err_buf_len, "Unsupported output container", ret);
        return LLME_ERR_UNSUPPORTED;
    }
    out_ctx->avoid_negative_ts = AVFMT_AVOID_NEG_TS_MAKE_NON_NEGATIVE;

    /* Pass 1: Probe each clip one-by-one (low RAM), clone Clip #1 streams, collect durations & verify codecs */
    for (int32_t ci = 0; ci < input_count; ci++) {
        if (cancel_flag && *cancel_flag) {
            copy_str(err_buf, err_buf_len, "Operation cancelled by user");
            rc = LLME_ERR_CANCELLED;
            goto cleanup;
        }

        struct stat st_buf;
        if (fstat(inputs[ci].fd, &st_buf) == 0 && st_buf.st_size > 0) {
            total_input_bytes += (int64_t)st_buf.st_size;
        }
        (void)lseek(inputs[ci].fd, 0, SEEK_SET);

        AVFormatContext *in_ctx = NULL;
        AVIOContext *in_avio = NULL;
        FdIoCtx in_io;
        rc = open_input_fd(inputs[ci].fd, inputs[ci].filename_hint, cancel_flag, &in_ctx, &in_avio, &in_io, err_buf, err_buf_len);
        if (rc != LLME_OK) goto cleanup;

        int64_t dur = (in_ctx->duration != AV_NOPTS_VALUE && in_ctx->duration > 0) ? in_ctx->duration : 0;
        clip_durs_us[ci] = dur;
        total_duration_us += dur;

        if (ci == 0) {
            int count_m = 0;
            for (unsigned int s = 0; s < in_ctx->nb_streams; s++) {
                if (is_mergeable_stream(in_ctx->streams[s])) count_m++;
            }
            if (count_m == 0) {
                close_input_fd(&in_ctx, &in_avio);
                copy_str(err_buf, err_buf_len, "Base clip contains no mergeable video, audio, or subtitle tracks");
                rc = LLME_ERR_INVALID_MEDIA;
                goto cleanup;
            }

            out_kinds = (enum AVMediaType *)calloc((size_t)count_m, sizeof(enum AVMediaType));
            out_kind_ord = (int *)calloc((size_t)count_m, sizeof(int));
            out_codec_ids = (enum AVCodecID *)calloc((size_t)count_m, sizeof(enum AVCodecID));
            if (!out_kinds || !out_kind_ord || !out_codec_ids) {
                close_input_fd(&in_ctx, &in_avio);
                copy_str(err_buf, err_buf_len, "Out of memory allocating stream descriptors");
                rc = LLME_ERR_FFMPEG;
                goto cleanup;
            }

            int v_ord = 0, a_ord = 0, s_ord = 0;
            for (unsigned int s = 0; s < in_ctx->nb_streams; s++) {
                AVStream *in_st = in_ctx->streams[s];
                if (!is_mergeable_stream(in_st)) continue;

                AVStream *out_st = avformat_new_stream(out_ctx, NULL);
                if (!out_st) {
                    close_input_fd(&in_ctx, &in_avio);
                    copy_str(err_buf, err_buf_len, "Failed to allocate output stream");
                    rc = LLME_ERR_FFMPEG;
                    goto cleanup;
                }
                ret = avcodec_parameters_copy(out_st->codecpar, in_st->codecpar);
                if (ret < 0) {
                    close_input_fd(&in_ctx, &in_avio);
                    set_av_err(err_buf, err_buf_len, "Failed to copy stream parameters", ret);
                    rc = LLME_ERR_FFMPEG;
                    goto cleanup;
                }
                out_st->codecpar->codec_tag = 0;
                out_st->time_base = in_st->time_base;
                out_st->avg_frame_rate = in_st->avg_frame_rate;
                out_st->r_frame_rate = in_st->r_frame_rate;
                out_st->sample_aspect_ratio = in_st->sample_aspect_ratio;
                out_st->disposition = in_st->disposition;
                av_dict_copy(&out_st->metadata, in_st->metadata, 0);

                out_kinds[out_idx] = in_st->codecpar->codec_type;
                out_codec_ids[out_idx] = in_st->codecpar->codec_id;
                if (in_st->codecpar->codec_type == AVMEDIA_TYPE_VIDEO) out_kind_ord[out_idx] = v_ord++;
                else if (in_st->codecpar->codec_type == AVMEDIA_TYPE_AUDIO) out_kind_ord[out_idx] = a_ord++;
                else out_kind_ord[out_idx] = s_ord++;
                out_idx++;
            }
            av_dict_copy(&out_ctx->metadata, in_ctx->metadata, 0);
        } else {
            /* Verify primary video/audio codec compatibility against Base (#1) */
            int v_ord = 0, a_ord = 0, s_ord = 0;
            int matched_required = 0;
            int required_av = 0;
            for (int m = 0; m < out_idx; m++) {
                if (out_kinds[m] == AVMEDIA_TYPE_VIDEO || out_kinds[m] == AVMEDIA_TYPE_AUDIO) {
                    required_av++;
                }
            }
            for (unsigned int s = 0; s < in_ctx->nb_streams; s++) {
                AVStream *in_st = in_ctx->streams[s];
                if (!is_mergeable_stream(in_st)) continue;
                enum AVMediaType k = in_st->codecpar->codec_type;
                int ord = (k == AVMEDIA_TYPE_VIDEO) ? v_ord++ : (k == AVMEDIA_TYPE_AUDIO ? a_ord++ : s_ord++);
                for (int m = 0; m < out_idx; m++) {
                    if (out_kinds[m] == k && out_kind_ord[m] == ord) {
                        if (in_st->codecpar->codec_id != out_codec_ids[m]) {
                            close_input_fd(&in_ctx, &in_avio);
                            snprintf(err_buf, err_buf_len, "Clip #%d codec does not match Clip #1", ci + 1);
                            rc = LLME_ERR_INVALID_MEDIA;
                            goto cleanup;
                        }
                        if (k == AVMEDIA_TYPE_VIDEO || k == AVMEDIA_TYPE_AUDIO) {
                            matched_required++;
                        }
                        break;
                    }
                }
            }
            if (matched_required < required_av) {
                close_input_fd(&in_ctx, &in_avio);
                snprintf(err_buf, err_buf_len, "Clip #%d is missing required video/audio streams from Clip #1", ci + 1);
                rc = LLME_ERR_INVALID_MEDIA;
                goto cleanup;
            }
        }

        close_input_fd(&in_ctx, &in_avio);
    }

    /* Optional auto-chapters at each clip boundary */
    if (create_chapters && total_duration_us > 0) {
        out_ctx->chapters = (AVChapter **)av_calloc((size_t)input_count, sizeof(AVChapter *));
        if (out_ctx->chapters) {
            int64_t cum_us = 0;
            unsigned int ch_ok = 0;
            for (int32_t ci = 0; ci < input_count; ci++) {
                int64_t d = (clip_durs_us[ci] > 0) ? clip_durs_us[ci] : 1000000LL;
                AVChapter *ch = (AVChapter *)av_mallocz(sizeof(AVChapter));
                if (!ch) break;
                ch->id = ci + 1;
                ch->time_base = (AVRational){1, 1000000};
                ch->start = cum_us;
                ch->end = cum_us + d;
                char title_buf[256];
                derive_chapter_title(inputs[ci].chapter_title, inputs[ci].filename_hint, ci, title_buf, sizeof(title_buf));
                av_dict_set(&ch->metadata, "title", title_buf, 0);
                out_ctx->chapters[ch_ok++] = ch;
                cum_us += d;
            }
            out_ctx->nb_chapters = ch_ok;
        }
    }

    /* Prepare output AVIO */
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
    out_avio = out_buf ? avio_alloc_context(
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

    g_last_av_err[0] = '\0';
    ret = avformat_write_header(out_ctx, NULL);
    if (ret < 0) {
        set_av_err(err_buf, err_buf_len, "Container does not accept merged streams", ret);
        rc = (out_io.last_errno == ENOSPC) ? LLME_ERR_NO_SPACE : LLME_ERR_UNSUPPORTED;
        goto cleanup_out_avio;
    }

    ts_states = (StreamTsState *)calloc((size_t)out_idx, sizeof(StreamTsState));
    if (!ts_states) {
        copy_str(err_buf, err_buf_len, "Out of memory allocating stream timestamp state");
        rc = LLME_ERR_FFMPEG;
        goto cleanup_out_avio;
    }
    for (int m = 0; m < out_idx; m++) {
        AVStream *out_st = out_ctx->streams[m];
        ts_states[m].is_video = (out_st->codecpar->codec_type == AVMEDIA_TYPE_VIDEO) ? 1 : 0;
        ts_states[m].is_subtitle = (out_st->codecpar->codec_type == AVMEDIA_TYPE_SUBTITLE) ? 1 : 0;
        ts_states[m].out_tb = out_st->time_base;
        ts_states[m].fps = (out_st->avg_frame_rate.num > 0 && out_st->avg_frame_rate.den > 0)
            ? out_st->avg_frame_rate : out_st->r_frame_rate;
        ts_states[m].last_dts = AV_NOPTS_VALUE;
    }

    pkt = av_packet_alloc();
    if (!pkt) {
        copy_str(err_buf, err_buf_len, "Out of memory allocating AVPacket");
        rc = LLME_ERR_FFMPEG;
        goto cleanup_out_avio;
    }

    ProgressTracker prog;
    memset(&prog, 0, sizeof(prog));
    prog.total_duration_us = total_duration_us;
    prog.base_start_us = 0;
    prog.total_input_bytes = total_input_bytes;

    uint64_t packets_copied = 0;
    uint64_t completed_read_bytes = 0;
    int64_t clip_base_us = 0;

    /* Pass 2: Sequentially stream-copy each clip with seamless timestamp offsetting */
    for (int32_t ci = 0; ci < input_count && rc == LLME_OK; ci++) {
        if (cancel_flag && *cancel_flag) {
            copy_str(err_buf, err_buf_len, "Operation cancelled by user");
            rc = LLME_ERR_CANCELLED;
            break;
        }

        (void)lseek(inputs[ci].fd, 0, SEEK_SET);
        AVFormatContext *in_ctx = NULL;
        AVIOContext *in_avio = NULL;
        FdIoCtx in_io;
        rc = open_input_fd(inputs[ci].fd, inputs[ci].filename_hint, cancel_flag, &in_ctx, &in_avio, &in_io, err_buf, err_buf_len);
        if (rc != LLME_OK) break;

        int *stream_map = (int *)malloc(in_ctx->nb_streams * sizeof(int));
        if (!stream_map) {
            close_input_fd(&in_ctx, &in_avio);
            copy_str(err_buf, err_buf_len, "Out of memory allocating clip stream map");
            rc = LLME_ERR_FFMPEG;
            break;
        }
        for (unsigned int s = 0; s < in_ctx->nb_streams; s++) stream_map[s] = -1;

        int v_ord = 0, a_ord = 0, s_ord = 0;
        for (unsigned int s = 0; s < in_ctx->nb_streams; s++) {
            AVStream *in_st = in_ctx->streams[s];
            if (!is_mergeable_stream(in_st)) continue;
            enum AVMediaType k = in_st->codecpar->codec_type;
            int ord = (k == AVMEDIA_TYPE_VIDEO) ? v_ord++ : (k == AVMEDIA_TYPE_AUDIO ? a_ord++ : s_ord++);
            for (int m = 0; m < out_idx; m++) {
                if (out_kinds[m] == k && out_kind_ord[m] == ord && in_st->codecpar->codec_id == out_codec_ids[m]) {
                    stream_map[s] = m;
                    ts_states[m].in_tb = in_st->time_base;
                    break;
                }
            }
        }

        int64_t in_start_us = (in_ctx->start_time != AV_NOPTS_VALUE && in_ctx->start_time > 0) ? in_ctx->start_time : 0;
        int64_t clip_max_end_us = clip_base_us;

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
                    set_av_err(err_buf, err_buf_len, "Read error during merge stream copy", ret);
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
            StreamTsState *ts = &ts_states[mapped];

            if (in_start_us > 0) {
                int64_t shift_in = av_rescale_q(in_start_us, (AVRational){1, 1000000}, in_st->time_base);
                if (pkt->pts != AV_NOPTS_VALUE) pkt->pts -= shift_in;
                if (pkt->dts != AV_NOPTS_VALUE) pkt->dts -= shift_in;
            }

            int64_t raw_pts = (pkt->pts != AV_NOPTS_VALUE) ? pkt->pts : pkt->dts;
            av_packet_rescale_ts(pkt, in_st->time_base, out_st->time_base);

            int64_t offset_out = av_rescale_q(clip_base_us, (AVRational){1, 1000000}, out_st->time_base);
            if (pkt->pts != AV_NOPTS_VALUE) pkt->pts += offset_out;
            if (pkt->dts != AV_NOPTS_VALUE) pkt->dts += offset_out;
            pkt->pos = -1;
            pkt->stream_index = mapped;

            if (!ts->is_subtitle) {
                int64_t ref_ts = AV_NOPTS_VALUE;
                if (pkt->pts != AV_NOPTS_VALUE && pkt->dts != AV_NOPTS_VALUE) {
                    ref_ts = (pkt->pts > pkt->dts) ? pkt->pts : pkt->dts;
                } else if (pkt->pts != AV_NOPTS_VALUE) {
                    ref_ts = pkt->pts;
                } else if (pkt->dts != AV_NOPTS_VALUE) {
                    ref_ts = pkt->dts;
                }
                if (ref_ts != AV_NOPTS_VALUE) {
                    int64_t end_out = ref_ts + (pkt->duration > 0 ? pkt->duration : 0);
                    int64_t end_us = av_rescale_q(end_out, out_st->time_base, (AVRational){1, 1000000});
                    if (pkt->duration <= 0 && ts->is_video && ts->fps.num > 0 && ts->fps.den > 0) {
                        end_us += (int64_t)((1000000.0 * ts->fps.den) / (double)ts->fps.num);
                    }
                    if (end_us > clip_max_end_us) clip_max_end_us = end_us;
                }
            }

            uint64_t total_read_now = completed_read_bytes + in_io.bytes_transferred;
            if (ts->is_video) {
                AVPacket *queued = av_packet_alloc();
                if (!queued) {
                    av_packet_unref(pkt);
                    copy_str(err_buf, err_buf_len, "Out of memory queuing merged video packet");
                    rc = LLME_ERR_FFMPEG;
                    break;
                }
                av_packet_move_ref(queued, pkt);

                if (ts->mode_decided && ts->use_pts_pool) {
                    int64_t pval = (queued->pts != AV_NOPTS_VALUE) ? queued->pts :
                                   (queued->dts != AV_NOPTS_VALUE ? queued->dts :
                                    (ts->has_last_dts ? ts->last_dts + ts->frame_dur : offset_out));
                    pts_pool_insert(ts, pval);
                }

                ts->q[ts->q_len] = queued;
                ts->q_raw_pts[ts->q_len] = raw_pts;
                ts->q_len++;

                if (ts->q_len >= LLME_REORDER_CAP) {
                    if (!ts->mode_decided) decide_video_ts_mode(ts);
                    rc = pop_and_write_one_video(
                        out_ctx, ts, &prog, total_read_now, &out_io,
                        cancel_flag, progress_cb, user_data, &packets_copied, err_buf, err_buf_len
                    );
                    if (rc != LLME_OK) break;
                }
            } else {
                rc = write_packet_guarded(
                    out_ctx, ts, pkt, &prog, total_read_now, &out_io,
                    cancel_flag, progress_cb, user_data, &packets_copied, err_buf, err_buf_len
                );
                av_packet_unref(pkt);
                if (rc != LLME_OK) break;
            }
        }

        /* Flush buffered video packets cleanly at end of each clip before moving to the next */
        for (int m = 0; m < out_idx && rc == LLME_OK; m++) {
            if (!ts_states[m].is_video) continue;
            if (ts_states[m].q_len > 0 && !ts_states[m].mode_decided) {
                decide_video_ts_mode(&ts_states[m]);
            }
            while (ts_states[m].q_len > 0 && rc == LLME_OK) {
                rc = pop_and_write_one_video(
                    out_ctx, &ts_states[m], &prog, completed_read_bytes + in_io.bytes_transferred, &out_io,
                    cancel_flag, progress_cb, user_data, &packets_copied, err_buf, err_buf_len
                );
            }
            ts_states[m].mode_decided = 0;
            ts_states[m].use_pts_pool = 0;
            ts_states[m].pool_len = 0;
        }

        completed_read_bytes += in_io.bytes_transferred;
        free(stream_map);
        close_input_fd(&in_ctx, &in_avio);

        if (rc != LLME_OK) break;

        /* Advance clip_base_us safely past every stream's final written packet */
        int64_t next_base_us = (clip_max_end_us > clip_base_us)
            ? clip_max_end_us
            : (clip_base_us + (clip_durs_us[ci] > 0 ? clip_durs_us[ci] : 0));
        for (int m = 0; m < out_idx; m++) {
            if (!ts_states[m].is_subtitle && ts_states[m].has_last_dts) {
                int64_t last_us = av_rescale_q(ts_states[m].last_dts, ts_states[m].out_tb, (AVRational){1, 1000000}) + 1000LL;
                if (last_us > next_base_us) next_base_us = last_us;
            }
        }
        clip_base_us = next_base_us;
    }

    av_packet_free(&pkt);

    if (rc == LLME_OK) {
        g_last_av_err[0] = '\0';
        ret = av_write_trailer(out_ctx);
        avio_flush(out_ctx->pb);
        if (ret < 0) {
            if (out_io.last_errno == ENOSPC || ret == AVERROR(ENOSPC)) {
                copy_str(err_buf, err_buf_len, "Not enough storage space writing file trailer");
                rc = LLME_ERR_NO_SPACE;
            } else {
                set_av_err(err_buf, err_buf_len, "Failed to finalize merged container", ret);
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
    if (ts_states) {
        for (int m = 0; m < out_idx; m++) {
            for (int q = 0; q < ts_states[m].q_len; q++) {
                av_packet_free(&ts_states[m].q[q]);
            }
        }
        free(ts_states);
    }
    avformat_free_context(out_ctx);
    out_ctx = NULL;
    av_freep(&out_avio->buffer);
    avio_context_free(&out_avio);

cleanup:
    if (pkt) av_packet_free(&pkt);
    if (out_ctx) avformat_free_context(out_ctx);
    free(out_kinds);
    free(out_kind_ord);
    free(out_codec_ids);
    free(clip_durs_us);
    return rc;
}

const char *llme_ffmpeg_version(void) {
    return av_version_info();
}
