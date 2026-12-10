use crate::error::LlmeError;
use crate::model::{CancelToken, MediaInfo, ProgressUpdate, RemuxStats, TrackInfo, TrackKind};
use libc::{c_char, c_double, c_void};
use llme_ffmpeg_sys as sys;
use std::ffi::{CStr, CString};
use std::fs::File;
use std::path::Path;

#[cfg(unix)]
use std::os::fd::AsRawFd;

pub struct RemuxRequest<'a> {
    pub input_fd: i32,
    pub input_hint: &'a str,
    pub output_fd: i32,
    pub output_format: Option<&'a str>,
    pub output_hint: &'a str,
    pub keep_indices: &'a [i32],
}

fn c_buf_to_string(buf: &[c_char]) -> String {
    // SAFETY: c_char has size 1 and same alignment as u8; reading bytes within slice bounds is safe.
    let bytes = unsafe { std::slice::from_raw_parts(buf.as_ptr().cast::<u8>(), buf.len()) };
    let len = bytes.iter().position(|&b| b == 0).unwrap_or(bytes.len());
    String::from_utf8_lossy(&bytes[..len]).into_owned()
}

fn map_rc(rc: i32, err_msg: String) -> LlmeError {
    match rc {
        sys::LLME_ERR_INVALID_ARG => LlmeError::InvalidArgument(err_msg),
        sys::LLME_ERR_INVALID_MEDIA => LlmeError::InvalidMedia(err_msg),
        sys::LLME_ERR_UNSUPPORTED => LlmeError::UnsupportedContainer(err_msg),
        sys::LLME_ERR_CANCELLED => LlmeError::Cancelled,
        sys::LLME_ERR_NO_SPACE => LlmeError::NotEnoughSpace(err_msg),
        sys::LLME_ERR_IO => LlmeError::IoError(err_msg),
        _ => LlmeError::EngineError(err_msg),
    }
}

fn map_kind(kind: i32) -> TrackKind {
    match kind {
        sys::LLME_TRACK_VIDEO => TrackKind::Video,
        sys::LLME_TRACK_AUDIO => TrackKind::Audio,
        sys::LLME_TRACK_SUBTITLE => TrackKind::Subtitle,
        sys::LLME_TRACK_ATTACHMENT => TrackKind::Attachment,
        sys::LLME_TRACK_DATA => TrackKind::Data,
        _ => TrackKind::Unknown,
    }
}

pub fn ffmpeg_version() -> String {
    // SAFETY: llme_ffmpeg_version returns a static null-terminated string from FFmpeg.
    unsafe {
        let ptr = sys::llme_ffmpeg_version();
        if ptr.is_null() {
            "unknown".to_string()
        } else {
            CStr::from_ptr(ptr).to_string_lossy().into_owned()
        }
    }
}

pub fn inspect_fd(input_fd: i32, filename_hint: &str) -> Result<MediaInfo, LlmeError> {
    if input_fd < 0 {
        return Err(LlmeError::InvalidArgument(
            "Negative input file descriptor".to_string(),
        ));
    }
    let c_hint = CString::new(filename_hint)
        .map_err(|_| LlmeError::InvalidArgument("Filename contains null byte".to_string()))?;
    let mut raw = sys::LlmeMediaInfo::default();
    let mut err_buf = [0 as c_char; 512];

    // SAFETY: Pointers are valid for the duration of the FFI call.
    let rc = unsafe {
        sys::llme_probe_fd(
            input_fd,
            c_hint.as_ptr(),
            &mut raw,
            err_buf.as_mut_ptr(),
            err_buf.len(),
        )
    };
    if rc != sys::LLME_OK {
        return Err(map_rc(rc, c_buf_to_string(&err_buf)));
    }

    let mut tracks = Vec::with_capacity(raw.track_count.max(0) as usize);
    if !raw.tracks.is_null() && raw.track_count > 0 {
        // SAFETY: C allocated track_count contiguous LlmeTrackInfo structs.
        let slice = unsafe { std::slice::from_raw_parts(raw.tracks, raw.track_count as usize) };
        for t in slice {
            tracks.push(TrackInfo {
                stream_index: t.stream_index,
                kind: map_kind(t.kind),
                codec_name: c_buf_to_string(&t.codec_name),
                codec_long_name: c_buf_to_string(&t.codec_long_name),
                language: c_buf_to_string(&t.language),
                title: c_buf_to_string(&t.title),
                bitrate: t.bitrate,
                is_default: t.is_default != 0,
                is_forced: t.is_forced != 0,
                is_attached_pic: t.is_attached_pic != 0,
                width: t.width,
                height: t.height,
                sar_num: t.sar_num,
                sar_den: t.sar_den,
                fps: t.fps,
                bit_depth: t.bit_depth,
                hdr_type: c_buf_to_string(&t.hdr_type),
                rotation: t.rotation,
                channels: t.channels,
                channel_layout: c_buf_to_string(&t.channel_layout),
                sample_rate: t.sample_rate,
                is_bitmap_subtitle: t.is_bitmap_subtitle != 0,
            });
        }
    }

    let file_name = filename_hint
        .rsplit(['/', '\\'])
        .next()
        .unwrap_or(filename_hint)
        .to_string();
    let raw_fmt = c_buf_to_string(&raw.format_name);
    let raw_long = c_buf_to_string(&raw.format_long_name);
    let (format_name, format_long_name) =
        crate::format::normalize_container_format(&raw_fmt, &raw_long, &file_name);
    let info = MediaInfo {
        file_name,
        format_name,
        format_long_name,
        duration_us: raw.duration_us,
        file_size: raw.file_size,
        overall_bitrate: raw.overall_bitrate,
        chapter_count: raw.chapter_count,
        attachment_count: raw.attachment_count,
        tracks,
    };

    // SAFETY: Frees C-allocated tracks buffer once copied into Rust Vec.
    unsafe { sys::llme_free_media_info(&mut raw) };
    Ok(info)
}

struct ProgressTrampoline<'a> {
    cb: &'a mut dyn FnMut(ProgressUpdate),
}

unsafe extern "C" fn progress_callback(
    user_data: *mut c_void,
    progress_pct: c_double,
    bytes_written: u64,
    packets_copied: u64,
) {
    if user_data.is_null() {
        return;
    }
    // SAFETY: user_data points to a valid ProgressTrampoline on the caller's stack.
    let state = unsafe { &mut *(user_data as *mut ProgressTrampoline<'_>) };
    (state.cb)(ProgressUpdate {
        progress_pct,
        bytes_written,
        packets_copied,
    });
}

pub fn remux_fd<F>(
    req: &RemuxRequest<'_>,
    cancel: Option<&CancelToken>,
    mut on_progress: F,
) -> Result<RemuxStats, LlmeError>
where
    F: FnMut(ProgressUpdate),
{
    if req.keep_indices.is_empty() {
        return Err(LlmeError::InvalidArgument(
            "At least one track must be selected".to_string(),
        ));
    }
    if cancel.is_some_and(CancelToken::is_cancelled) {
        return Err(LlmeError::Cancelled);
    }

    let c_in_hint = CString::new(req.input_hint)
        .map_err(|_| LlmeError::InvalidArgument("Input hint contains null byte".to_string()))?;
    let c_out_hint = CString::new(req.output_hint)
        .map_err(|_| LlmeError::InvalidArgument("Output hint contains null byte".to_string()))?;
    let c_out_fmt = match req.output_format {
        Some(f) if !f.is_empty() => Some(CString::new(f).map_err(|_| {
            LlmeError::InvalidArgument("Output format contains null byte".to_string())
        })?),
        _ => None,
    };

    let mut trampoline = ProgressTrampoline {
        cb: &mut on_progress,
    };
    let mut stats = sys::LlmeRemuxStats::default();
    let mut err_buf = [0 as c_char; 512];
    let cancel_ptr = cancel.map_or(std::ptr::null(), CancelToken::as_ptr);

    // SAFETY: All pointers remain valid for the synchronous FFI call duration.
    let rc = unsafe {
        sys::llme_remux_fd(
            req.input_fd,
            c_in_hint.as_ptr(),
            req.output_fd,
            c_out_fmt.as_ref().map_or(std::ptr::null(), |s| s.as_ptr()),
            c_out_hint.as_ptr(),
            req.keep_indices.as_ptr(),
            req.keep_indices.len() as i32,
            cancel_ptr,
            Some(progress_callback),
            (&mut trampoline as *mut ProgressTrampoline<'_>).cast::<c_void>(),
            &mut stats,
            err_buf.as_mut_ptr(),
            err_buf.len(),
        )
    };

    if rc != sys::LLME_OK {
        return Err(map_rc(rc, c_buf_to_string(&err_buf)));
    }
    Ok(RemuxStats {
        bytes_written: stats.bytes_written,
        packets_copied: stats.packets_copied,
    })
}

#[cfg(unix)]
pub fn inspect_path(path: &Path) -> Result<MediaInfo, LlmeError> {
    let file = File::open(path).map_err(|e| LlmeError::IoError(e.to_string()))?;
    let hint = path.file_name().and_then(|s| s.to_str()).unwrap_or("input");
    inspect_fd(file.as_raw_fd(), hint)
}

#[cfg(unix)]
pub fn remux_path<F>(
    input_path: &Path,
    output_path: &Path,
    output_format: Option<&str>,
    keep_indices: &[i32],
    cancel: Option<&CancelToken>,
    on_progress: F,
) -> Result<RemuxStats, LlmeError>
where
    F: FnMut(ProgressUpdate),
{
    let in_file = File::open(input_path).map_err(|e| LlmeError::IoError(e.to_string()))?;
    let out_file = File::create(output_path).map_err(|e| LlmeError::IoError(e.to_string()))?;
    let in_hint = input_path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("input");
    let out_hint = output_path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("output.mkv");

    let req = RemuxRequest {
        input_fd: in_file.as_raw_fd(),
        input_hint: in_hint,
        output_fd: out_file.as_raw_fd(),
        output_format,
        output_hint: out_hint,
        keep_indices,
    };

    let res = remux_fd(&req, cancel, on_progress);
    if res.is_err() {
        drop(out_file);
        let _ = std::fs::remove_file(output_path);
    }
    res
}
