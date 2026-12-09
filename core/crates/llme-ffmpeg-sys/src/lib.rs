use libc::{c_char, c_double, c_void, size_t};

pub const LLME_OK: i32 = 0;
pub const LLME_ERR_INVALID_ARG: i32 = -1;
pub const LLME_ERR_INVALID_MEDIA: i32 = -2;
pub const LLME_ERR_UNSUPPORTED: i32 = -3;
pub const LLME_ERR_CANCELLED: i32 = -4;
pub const LLME_ERR_NO_SPACE: i32 = -5;
pub const LLME_ERR_IO: i32 = -6;
pub const LLME_ERR_FFMPEG: i32 = -7;

pub const LLME_TRACK_UNKNOWN: i32 = 0;
pub const LLME_TRACK_VIDEO: i32 = 1;
pub const LLME_TRACK_AUDIO: i32 = 2;
pub const LLME_TRACK_SUBTITLE: i32 = 3;
pub const LLME_TRACK_ATTACHMENT: i32 = 4;
pub const LLME_TRACK_DATA: i32 = 5;

#[repr(C)]
#[derive(Debug, Clone)]
pub struct LlmeTrackInfo {
    pub stream_index: i32,
    pub kind: i32,
    pub codec_id: i32,
    pub codec_name: [c_char; 64],
    pub codec_long_name: [c_char; 128],
    pub language: [c_char; 32],
    pub title: [c_char; 256],
    pub bitrate: i64,
    pub is_default: i32,
    pub is_forced: i32,
    pub is_attached_pic: i32,
    pub width: i32,
    pub height: i32,
    pub sar_num: i32,
    pub sar_den: i32,
    pub fps: c_double,
    pub bit_depth: i32,
    pub hdr_type: [c_char; 32],
    pub rotation: i32,
    pub channels: i32,
    pub channel_layout: [c_char; 64],
    pub sample_rate: i32,
    pub is_bitmap_subtitle: i32,
}

#[repr(C)]
#[derive(Debug)]
pub struct LlmeMediaInfo {
    pub format_name: [c_char; 64],
    pub format_long_name: [c_char; 128],
    pub duration_us: i64,
    pub file_size: i64,
    pub overall_bitrate: i64,
    pub chapter_count: i32,
    pub attachment_count: i32,
    pub track_count: i32,
    pub tracks: *mut LlmeTrackInfo,
}

impl Default for LlmeMediaInfo {
    fn default() -> Self {
        // SAFETY: Zeroed C struct with null pointer is valid before probing.
        unsafe { std::mem::zeroed() }
    }
}

#[repr(C)]
#[derive(Debug, Default, Clone, Copy)]
pub struct LlmeRemuxStats {
    pub bytes_written: u64,
    pub packets_copied: u64,
}

pub type LlmeProgressFn = Option<
    unsafe extern "C" fn(
        user_data: *mut c_void,
        progress_pct: c_double,
        bytes_written: u64,
        packets_copied: u64,
    ),
>;

extern "C" {
    pub fn llme_probe_fd(
        input_fd: i32,
        filename_hint: *const c_char,
        out_info: *mut LlmeMediaInfo,
        err_buf: *mut c_char,
        err_buf_len: size_t,
    ) -> i32;

    pub fn llme_free_media_info(info: *mut LlmeMediaInfo);

    pub fn llme_remux_fd(
        input_fd: i32,
        input_hint: *const c_char,
        output_fd: i32,
        output_format: *const c_char,
        output_hint: *const c_char,
        keep_indices: *const i32,
        keep_count: i32,
        cancel_flag: *const i32,
        progress_cb: LlmeProgressFn,
        user_data: *mut c_void,
        out_stats: *mut LlmeRemuxStats,
        err_buf: *mut c_char,
        err_buf_len: size_t,
    ) -> i32;

    pub fn llme_ffmpeg_version() -> *const c_char;
}
