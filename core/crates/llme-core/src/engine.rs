use crate::error::LlmeError;
use crate::model::{
    CancelToken, ChapterInfo, ExternalSourceMuxInput, KeyframePair, MediaInfo, MergeClipInput,
    ProgressUpdate, RemuxStats, TrackInfo, TrackKind, TrackMetaOverride,
};
use crate::naming::normalize_language_for_container;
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
    pub track_overrides: &'a [TrackMetaOverride],
}

struct OwnedMetaOverrides {
    _titles: Vec<Option<CString>>,
    _langs: Vec<Option<CString>>,
    specs: Vec<sys::LlmeTrackMetaOverride>,
}

fn build_c_meta_overrides(
    overrides: &[TrackMetaOverride],
    container_hint: Option<&str>,
) -> Result<OwnedMetaOverrides, LlmeError> {
    let mut titles = Vec::with_capacity(overrides.len());
    let mut langs = Vec::with_capacity(overrides.len());
    let mut specs = Vec::with_capacity(overrides.len());

    for ov in overrides {
        let c_title = match ov.title {
            Some(ref t) => Some(CString::new(t.trim()).map_err(|_| {
                LlmeError::InvalidArgument("Track title contains null byte".to_string())
            })?),
            None => None,
        };
        let c_lang = match ov.language {
            Some(ref l) => {
                let norm = normalize_language_for_container(l, container_hint);
                Some(CString::new(norm).map_err(|_| {
                    LlmeError::InvalidArgument("Track language contains null byte".to_string())
                })?)
            }
            None => None,
        };
        let title_ptr = c_title.as_ref().map_or(std::ptr::null(), |s| s.as_ptr());
        let lang_ptr = c_lang.as_ref().map_or(std::ptr::null(), |s| s.as_ptr());
        titles.push(c_title);
        langs.push(c_lang);
        specs.push(sys::LlmeTrackMetaOverride {
            stream_index: ov.stream_index,
            title: title_ptr,
            language: lang_ptr,
            set_default: match ov.set_default {
                Some(true) => 1,
                Some(false) => 0,
                None => -1,
            },
            set_forced: match ov.set_forced {
                Some(true) => 1,
                Some(false) => 0,
                None => -1,
            },
        });
    }

    Ok(OwnedMetaOverrides {
        _titles: titles,
        _langs: langs,
        specs,
    })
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
    let mut chapters = Vec::with_capacity(raw.chapter_count.max(0) as usize);
    if !raw.chapters.is_null() && raw.chapter_count > 0 {
        // SAFETY: C allocated chapter_count contiguous LlmeChapterInfo structs.
        let ch_slice =
            unsafe { std::slice::from_raw_parts(raw.chapters, raw.chapter_count as usize) };
        for ch in ch_slice {
            chapters.push(ChapterInfo {
                title: c_buf_to_string(&ch.title),
                start_us: ch.start_us,
                end_us: ch.end_us,
            });
        }
    }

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
        chapters,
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
    on_progress: F,
) -> Result<RemuxStats, LlmeError>
where
    F: FnMut(ProgressUpdate),
{
    remux_range_fd(req, 0, 0, cancel, on_progress)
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
        track_overrides: &[],
    };

    let res = remux_fd(&req, cancel, on_progress);
    if res.is_err() {
        drop(out_file);
        let _ = std::fs::remove_file(output_path);
    }
    res
}

pub struct MuxRequest<'a> {
    pub primary_fd: i32,
    pub primary_hint: &'a str,
    pub keep_indices: &'a [i32],
    pub primary_overrides: &'a [TrackMetaOverride],
    pub external_inputs: &'a [ExternalSourceMuxInput],
    pub output_fd: i32,
    pub output_format: Option<&'a str>,
    pub output_hint: &'a str,
}

pub fn mux_fds<F>(
    req: &MuxRequest<'_>,
    cancel: Option<&CancelToken>,
    mut on_progress: F,
) -> Result<RemuxStats, LlmeError>
where
    F: FnMut(ProgressUpdate),
{
    let ext_track_total: usize = req.external_inputs.iter().map(|s| s.tracks.len()).sum();
    if req.keep_indices.is_empty() && ext_track_total == 0 {
        return Err(LlmeError::InvalidArgument(
            "At least one track must be selected".to_string(),
        ));
    }
    if cancel.is_some_and(CancelToken::is_cancelled) {
        return Err(LlmeError::Cancelled);
    }

    let c_in_hint = CString::new(req.primary_hint)
        .map_err(|_| LlmeError::InvalidArgument("Input hint contains null byte".to_string()))?;
    let c_out_hint = CString::new(req.output_hint)
        .map_err(|_| LlmeError::InvalidArgument("Output hint contains null byte".to_string()))?;
    let c_out_fmt = match req.output_format {
        Some(f) if !f.is_empty() => Some(CString::new(f).map_err(|_| {
            LlmeError::InvalidArgument("Output format contains null byte".to_string())
        })?),
        _ => None,
    };

    // Keep owned CStrings alive across the FFI call
    let mut c_ext_hints: Vec<CString> = Vec::with_capacity(req.external_inputs.len());
    let mut c_ext_strings: Vec<CString> = Vec::new();
    let mut c_ext_track_vecs: Vec<Vec<sys::LlmeExternalTrackSpec>> =
        Vec::with_capacity(req.external_inputs.len());

    // Pre-allocate string storage so pointers stay stable
    for src in req.external_inputs {
        c_ext_hints.push(CString::new(src.input_hint.as_str()).map_err(|_| {
            LlmeError::InvalidArgument("External hint contains null byte".to_string())
        })?);
        for tr in &src.tracks {
            if let Some(ref title) = tr.title {
                if !title.is_empty() {
                    c_ext_strings.push(CString::new(title.as_str()).map_err(|_| {
                        LlmeError::InvalidArgument("Track title contains null byte".to_string())
                    })?);
                }
            }
            if let Some(ref lang) = tr.language {
                if !lang.is_empty() {
                    c_ext_strings.push(CString::new(lang.as_str()).map_err(|_| {
                        LlmeError::InvalidArgument("Track language contains null byte".to_string())
                    })?);
                }
            }
        }
    }

    let mut str_cursor = 0usize;
    for src in req.external_inputs {
        if src.tracks.is_empty() {
            return Err(LlmeError::InvalidArgument(
                "External input must include at least one track".to_string(),
            ));
        }
        let mut tvec = Vec::with_capacity(src.tracks.len());
        for tr in &src.tracks {
            let title_ptr = match tr.title {
                Some(ref t) if !t.is_empty() => {
                    let p = c_ext_strings[str_cursor].as_ptr();
                    str_cursor += 1;
                    p
                }
                _ => std::ptr::null(),
            };
            let lang_ptr = match tr.language {
                Some(ref l) if !l.is_empty() => {
                    let p = c_ext_strings[str_cursor].as_ptr();
                    str_cursor += 1;
                    p
                }
                _ => std::ptr::null(),
            };
            let set_default = match tr.set_default {
                Some(true) => 1,
                Some(false) => 0,
                None => -1,
            };
            let set_forced = match tr.set_forced {
                Some(true) => 1,
                Some(false) => 0,
                None => -1,
            };
            tvec.push(sys::LlmeExternalTrackSpec {
                stream_index: tr.stream_index,
                delay_ms: tr.delay_ms,
                ts_scale: if tr.ts_scale > 0.0 { tr.ts_scale } else { 1.0 },
                clamp_duration_us: tr.clamp_duration_us.max(0),
                title: title_ptr,
                language: lang_ptr,
                set_default,
                set_forced,
            });
        }
        c_ext_track_vecs.push(tvec);
    }

    let c_ext_inputs: Vec<sys::LlmeExternalInputSpec> = req
        .external_inputs
        .iter()
        .enumerate()
        .map(|(i, src)| sys::LlmeExternalInputSpec {
            fd: src.input_fd,
            filename_hint: c_ext_hints[i].as_ptr(),
            tracks: c_ext_track_vecs[i].as_ptr(),
            track_count: c_ext_track_vecs[i].len() as i32,
        })
        .collect();

    let mut trampoline = ProgressTrampoline {
        cb: &mut on_progress,
    };
    let mut stats = sys::LlmeRemuxStats::default();
    let mut err_buf = [0 as c_char; 512];
    let cancel_ptr = cancel.map_or(std::ptr::null(), CancelToken::as_ptr);

    let keep_ptr = if req.keep_indices.is_empty() {
        std::ptr::null()
    } else {
        req.keep_indices.as_ptr()
    };
    let ext_ptr = if c_ext_inputs.is_empty() {
        std::ptr::null()
    } else {
        c_ext_inputs.as_ptr()
    };

    // SAFETY: All owned CStrings, track specs, and input slices live until after llme_mux_fds returns.
    let owned_prim_ov = build_c_meta_overrides(
        req.primary_overrides,
        req.output_format.or(Some(req.output_hint)),
    )?;
    let prim_ov_ptr = if owned_prim_ov.specs.is_empty() {
        std::ptr::null()
    } else {
        owned_prim_ov.specs.as_ptr()
    };

    let rc = unsafe {
        sys::llme_mux_fds(
            req.primary_fd,
            c_in_hint.as_ptr(),
            keep_ptr,
            req.keep_indices.len() as i32,
            prim_ov_ptr,
            owned_prim_ov.specs.len() as i32,
            ext_ptr,
            c_ext_inputs.len() as i32,
            req.output_fd,
            c_out_fmt.as_ref().map_or(std::ptr::null(), |s| s.as_ptr()),
            c_out_hint.as_ptr(),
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

pub fn find_keyframes_fd(
    input_fd: i32,
    filename_hint: &str,
    video_stream_index: i32,
    target_us: i64,
) -> Result<KeyframePair, LlmeError> {
    if input_fd < 0 {
        return Err(LlmeError::InvalidArgument(
            "Negative input file descriptor".to_string(),
        ));
    }
    let c_hint = CString::new(filename_hint)
        .map_err(|_| LlmeError::InvalidArgument("Filename contains null byte".to_string()))?;
    let mut raw = sys::LlmeKeyframePair::default();
    let mut err_buf = [0 as c_char; 512];

    // SAFETY: Pointers remain valid for the duration of the synchronous FFI call.
    let rc = unsafe {
        sys::llme_find_keyframes_fd(
            input_fd,
            c_hint.as_ptr(),
            video_stream_index,
            target_us,
            &mut raw,
            err_buf.as_mut_ptr(),
            err_buf.len(),
        )
    };
    if rc != sys::LLME_OK {
        return Err(map_rc(rc, c_buf_to_string(&err_buf)));
    }
    Ok(KeyframePair {
        has_video: raw.has_video != 0,
        is_exact: raw.is_exact != 0,
        prev_keyframe_us: raw.prev_keyframe_us,
        next_keyframe_us: raw.next_keyframe_us,
    })
}

pub fn remux_range_fd<F>(
    req: &RemuxRequest<'_>,
    trim_start_us: i64,
    trim_end_us: i64,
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
    let owned_ov = build_c_meta_overrides(
        req.track_overrides,
        req.output_format.or(Some(req.output_hint)),
    )?;
    let ov_ptr = if owned_ov.specs.is_empty() {
        std::ptr::null()
    } else {
        owned_ov.specs.as_ptr()
    };

    let rc = unsafe {
        sys::llme_remux_range_fd(
            req.input_fd,
            c_in_hint.as_ptr(),
            req.output_fd,
            c_out_fmt.as_ref().map_or(std::ptr::null(), |s| s.as_ptr()),
            c_out_hint.as_ptr(),
            req.keep_indices.as_ptr(),
            req.keep_indices.len() as i32,
            trim_start_us,
            trim_end_us,
            ov_ptr,
            owned_ov.specs.len() as i32,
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

pub struct MergeRequest<'a> {
    pub inputs: &'a [MergeClipInput],
    pub output_fd: i32,
    pub output_format: Option<&'a str>,
    pub output_hint: &'a str,
    pub create_chapters: bool,
}

pub fn merge_fds<F>(
    req: &MergeRequest<'_>,
    cancel: Option<&CancelToken>,
    mut on_progress: F,
) -> Result<RemuxStats, LlmeError>
where
    F: FnMut(ProgressUpdate),
{
    if req.inputs.len() < 2 {
        return Err(LlmeError::InvalidArgument(
            "At least 2 clips are required for lossless merge".to_string(),
        ));
    }
    if cancel.is_some_and(CancelToken::is_cancelled) {
        return Err(LlmeError::Cancelled);
    }

    let c_out_hint = CString::new(req.output_hint)
        .map_err(|_| LlmeError::InvalidArgument("Output hint contains null byte".to_string()))?;
    let c_out_fmt = match req.output_format {
        Some(f) if !f.is_empty() => Some(CString::new(f).map_err(|_| {
            LlmeError::InvalidArgument("Output format contains null byte".to_string())
        })?),
        _ => None,
    };

    let mut c_hints: Vec<CString> = Vec::with_capacity(req.inputs.len());
    let mut c_titles: Vec<Option<CString>> = Vec::with_capacity(req.inputs.len());
    for inp in req.inputs {
        c_hints.push(CString::new(inp.input_hint.as_str()).map_err(|_| {
            LlmeError::InvalidArgument("Clip filename contains null byte".to_string())
        })?);
        let title_cs = match inp.chapter_title {
            Some(ref t) if !t.is_empty() => Some(CString::new(t.as_str()).map_err(|_| {
                LlmeError::InvalidArgument("Chapter title contains null byte".to_string())
            })?),
            _ => None,
        };
        c_titles.push(title_cs);
    }

    let c_specs: Vec<sys::LlmeMergeInputSpec> = req
        .inputs
        .iter()
        .enumerate()
        .map(|(i, inp)| sys::LlmeMergeInputSpec {
            fd: inp.input_fd,
            filename_hint: c_hints[i].as_ptr(),
            chapter_title: c_titles[i]
                .as_ref()
                .map_or(std::ptr::null(), |s| s.as_ptr()),
        })
        .collect();

    let mut trampoline = ProgressTrampoline {
        cb: &mut on_progress,
    };
    let mut stats = sys::LlmeRemuxStats::default();
    let mut err_buf = [0 as c_char; 512];
    let cancel_ptr = cancel.map_or(std::ptr::null(), CancelToken::as_ptr);

    // SAFETY: All owned CStrings and input spec slice remain live until after llme_merge_fds returns.
    let rc = unsafe {
        sys::llme_merge_fds(
            c_specs.as_ptr(),
            c_specs.len() as i32,
            req.output_fd,
            c_out_fmt.as_ref().map_or(std::ptr::null(), |s| s.as_ptr()),
            c_out_hint.as_ptr(),
            i32::from(req.create_chapters),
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
