#ifndef LLME_FFMPEG_H
#define LLME_FFMPEG_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define LLME_OK                0
#define LLME_ERR_INVALID_ARG  -1
#define LLME_ERR_INVALID_MEDIA -2
#define LLME_ERR_UNSUPPORTED  -3
#define LLME_ERR_CANCELLED    -4
#define LLME_ERR_NO_SPACE     -5
#define LLME_ERR_IO           -6
#define LLME_ERR_FFMPEG       -7

#define LLME_TRACK_UNKNOWN    0
#define LLME_TRACK_VIDEO      1
#define LLME_TRACK_AUDIO      2
#define LLME_TRACK_SUBTITLE   3
#define LLME_TRACK_ATTACHMENT 4
#define LLME_TRACK_DATA       5

typedef struct {
    int32_t stream_index;
    int32_t kind;
    int32_t codec_id;
    char codec_name[64];
    char codec_long_name[128];
    char language[32];
    char title[256];
    int64_t bitrate;
    int32_t is_default;
    int32_t is_forced;
    int32_t is_attached_pic;

    /* Video */
    int32_t width;
    int32_t height;
    int32_t sar_num;
    int32_t sar_den;
    double fps;
    int32_t bit_depth;
    char hdr_type[32];
    int32_t rotation;

    /* Audio */
    int32_t channels;
    char channel_layout[64];
    int32_t sample_rate;

    /* Subtitle */
    int32_t is_bitmap_subtitle;
} LlmeTrackInfo;

typedef struct {
    char title[256];
    int64_t start_us;
    int64_t end_us;
} LlmeChapterInfo;

typedef struct {
    char format_name[64];
    char format_long_name[128];
    int64_t duration_us;
    int64_t file_size;
    int64_t overall_bitrate;
    int32_t chapter_count;
    int32_t attachment_count;
    int32_t track_count;
    LlmeTrackInfo *tracks;
    LlmeChapterInfo *chapters;
} LlmeMediaInfo;

typedef struct {
    int32_t has_video;
    int32_t is_exact;
    int64_t prev_keyframe_us;
    int64_t next_keyframe_us;
} LlmeKeyframePair;

typedef struct {
    uint64_t bytes_written;
    uint64_t packets_copied;
} LlmeRemuxStats;

typedef void (*LlmeProgressFn)(
    void *user_data,
    double progress_pct,
    uint64_t bytes_written,
    uint64_t packets_copied
);

int32_t llme_probe_fd(
    int32_t input_fd,
    const char *filename_hint,
    LlmeMediaInfo *out_info,
    char *err_buf,
    size_t err_buf_len
);

void llme_free_media_info(LlmeMediaInfo *info);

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
);


typedef struct {
    int32_t stream_index;
    const char *title;
    const char *language;
    int32_t set_default;
    int32_t set_forced;
} LlmeTrackMetaOverride;

typedef struct {
    int32_t stream_index;
    int64_t delay_ms;
    double ts_scale;
    int64_t clamp_duration_us;
    const char *title;
    const char *language;
    int32_t set_default;
    int32_t set_forced;
} LlmeExternalTrackSpec;

typedef struct {
    int32_t fd;
    const char *filename_hint;
    const LlmeExternalTrackSpec *tracks;
    int32_t track_count;
} LlmeExternalInputSpec;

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
);

int32_t llme_find_keyframes_fd(
    int32_t input_fd,
    const char *filename_hint,
    int32_t video_stream_index,
    int64_t target_us,
    LlmeKeyframePair *out_pair,
    char *err_buf,
    size_t err_buf_len
);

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
);

typedef struct {
    int32_t fd;
    const char *filename_hint;
    const char *chapter_title;
} LlmeMergeInputSpec;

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
);

const char *llme_ffmpeg_version(void);

#ifdef __cplusplus
}
#endif

#endif
