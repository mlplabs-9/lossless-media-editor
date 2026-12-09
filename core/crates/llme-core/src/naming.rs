use crate::model::{DuplicatePlan, MediaInfo, OutputFolder, OutputPlan, TrackInfo, TrackKind};
use std::collections::HashSet;

pub fn sanitize_filename(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    for ch in raw.chars() {
        if ch.is_control() {
            continue;
        }
        match ch {
            '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|' => out.push('_'),
            _ => out.push(ch),
        }
    }
    let trimmed = out.trim().trim_matches('.').trim();
    if trimmed.is_empty() {
        "output".to_string()
    } else {
        trimmed.to_string()
    }
}

pub fn file_stem_and_ext(filename: &str) -> (String, String) {
    let name = filename.rsplit(['/', '\\']).next().unwrap_or(filename);
    match name.rfind('.') {
        Some(pos) if pos > 0 => (name[..pos].to_string(), name[pos + 1..].to_lowercase()),
        _ => (name.to_string(), String::new()),
    }
}

fn is_mp4_compatible(track: &TrackInfo) -> bool {
    matches!(
        track.codec_name.as_str(),
        "h264" | "hevc" | "av1" | "mpeg4" | "vp9"
            | "aac" | "mp3" | "ac3" | "eac3" | "opus" | "flac" | "alac"
            | "mov_text"
    )
}

pub fn truncate_utf8_bytes(s: &str, max_bytes: usize) -> String {
    if s.len() <= max_bytes {
        return s.to_string();
    }
    let mut end = 0;
    for (idx, ch) in s.char_indices() {
        let next = idx + ch.len_utf8();
        if next > max_bytes {
            break;
        }
        end = next;
    }
    s[..end].trim_end().to_string()
}

fn build_safe_base(stem: &str, suffix: &str, ext: &str) -> String {
    // Reserve space for suffix, extension, and duplicate tag like " (999)" within 255 UTF-8 bytes
    let reserve = suffix.len() + ext.len() + 10;
    let max_stem = 255usize.saturating_sub(reserve).max(16);
    let trimmed_stem = truncate_utf8_bytes(&sanitize_filename(stem), max_stem);
    let safe_stem = if trimmed_stem.is_empty() { "output" } else { &trimmed_stem };
    format!("{safe_stem}{suffix}")
}

fn single_audio_container(codec: &str) -> (&'static str, &'static str) {
    if codec.starts_with("pcm_") {
        return ("wav", "wav");
    }
    match codec {
        "aac" | "alac" => ("m4a", "mp4"),
        "mp3" => ("mp3", "mp3"),
        "flac" => ("flac", "flac"),
        "opus" => ("opus", "opus"),
        "vorbis" => ("ogg", "ogg"),
        _ => ("mka", "matroska"),
    }
}

fn single_subtitle_container(codec: &str) -> (&'static str, &'static str) {
    match codec {
        "subrip" | "srt" | "mov_text" | "text" => ("srt", "srt"),
        "ass" | "ssa" => ("ass", "ass"),
        "webvtt" => ("vtt", "webvtt"),
        "hdmv_pgs_subtitle" | "pgssub" => ("sup", "sup"),
        _ => ("mks", "matroska"),
    }
}

pub fn plan_remux_output(info: &MediaInfo, keep_indices: &[i32]) -> OutputPlan {
    let (stem, in_ext) = file_stem_and_ext(&info.file_name);
    let base_name = build_safe_base(&stem, "_llme", "mkv");

    let kept: Vec<&TrackInfo> = keep_indices
        .iter()
        .filter_map(|idx| info.tracks.iter().find(|t| t.stream_index == *idx))
        .collect();

    let has_video = kept.iter().any(|t| t.kind == TrackKind::Video);
    let has_audio = kept.iter().any(|t| t.kind == TrackKind::Audio);
    let has_sub = kept.iter().any(|t| t.kind == TrackKind::Subtitle);

    if has_video {
        let (ext, fmt) = if in_ext == "mp4" && kept.iter().all(|t| is_mp4_compatible(t)) {
            ("mp4", "mp4")
        } else if in_ext == "mov" && kept.iter().all(|t| is_mp4_compatible(t)) {
            ("mov", "mov")
        } else if in_ext == "webm"
            && kept.iter().all(|t| matches!(t.codec_name.as_str(), "vp8" | "vp9" | "av1" | "opus" | "vorbis" | "webvtt"))
        {
            ("webm", "webm")
        } else {
            ("mkv", "matroska")
        };
        OutputPlan {
            base_name,
            extension: ext.to_string(),
            muxer_format: fmt.to_string(),
            auto_folder: OutputFolder::Videos,
        }
    } else if has_audio && !has_sub {
        let (ext, fmt) = if kept.len() == 1 {
            single_audio_container(&kept[0].codec_name)
        } else {
            ("mka", "matroska")
        };
        OutputPlan {
            base_name,
            extension: ext.to_string(),
            muxer_format: fmt.to_string(),
            auto_folder: OutputFolder::Audio,
        }
    } else if has_sub && !has_audio {
        let (ext, fmt) = if kept.len() == 1 {
            single_subtitle_container(&kept[0].codec_name)
        } else {
            ("mks", "matroska")
        };
        OutputPlan {
            base_name,
            extension: ext.to_string(),
            muxer_format: fmt.to_string(),
            auto_folder: OutputFolder::Subtitles,
        }
    } else {
        OutputPlan {
            base_name,
            extension: "mka".to_string(),
            muxer_format: "matroska".to_string(),
            auto_folder: OutputFolder::Audio,
        }
    }
}

pub fn plan_extract_output(info: &MediaInfo, track: &TrackInfo) -> OutputPlan {
    let (stem, in_ext) = file_stem_and_ext(&info.file_name);
    let clean_stem = sanitize_filename(&stem);
    let kind_ord = info
        .tracks
        .iter()
        .filter(|t| t.kind == track.kind)
        .position(|t| t.stream_index == track.stream_index)
        .map(|p| p + 1)
        .unwrap_or(1);
    let lang = if track.language.is_empty() || track.language == "und" {
        String::new()
    } else {
        format!("_{}", sanitize_filename(&track.language))
    };

    match track.kind {
        TrackKind::Video => {
            let (ext, fmt) = if in_ext == "mp4" && is_mp4_compatible(track) {
                ("mp4", "mp4")
            } else {
                ("mkv", "matroska")
            };
            OutputPlan {
                base_name: build_safe_base(&clean_stem, &format!("_video{kind_ord}"), ext),
                extension: ext.to_string(),
                muxer_format: fmt.to_string(),
                auto_folder: OutputFolder::Videos,
            }
        }
        TrackKind::Audio => {
            let (ext, fmt) = single_audio_container(&track.codec_name);
            OutputPlan {
                base_name: build_safe_base(&clean_stem, &format!("_audio{kind_ord}{lang}"), ext),
                extension: ext.to_string(),
                muxer_format: fmt.to_string(),
                auto_folder: OutputFolder::Audio,
            }
        }
        TrackKind::Subtitle => {
            let (ext, fmt) = single_subtitle_container(&track.codec_name);
            OutputPlan {
                base_name: build_safe_base(&clean_stem, &format!("_sub{kind_ord}{lang}"), ext),
                extension: ext.to_string(),
                muxer_format: fmt.to_string(),
                auto_folder: OutputFolder::Subtitles,
            }
        }
        _ => OutputPlan {
            base_name: format!("{clean_stem}_track{}", track.stream_index),
            extension: "mkv".to_string(),
            muxer_format: "matroska".to_string(),
            auto_folder: OutputFolder::Manual,
        },
    }
}

/// Implements LLME locked duplicate rules:
/// - 1st save: `name.ext` (no checkbox)
/// - 2nd save (only `name.ext` exists): `name (2).ext`, show neutral checkbox (checked by default)
///   to also rename existing to `name (1).ext`. If unchecked or system denies rename, existing stays
///   untouched and new file STILL starts at `(2)`.
/// - 3rd+ save (`(1)` or `(2)`+ already exists): `name (3).ext`, `(4)`, etc. with NO checkbox.
pub fn resolve_duplicate_name(
    existing_names: &[String],
    base_name: &str,
    extension: &str,
    rename_existing_to_1: bool,
    can_rename_existing: bool,
) -> DuplicatePlan {
    let ext_clean = extension.trim_start_matches('.').to_lowercase();
    let clean = truncate_utf8_bytes(&sanitize_filename(base_name), 255usize.saturating_sub(ext_clean.len() + 10).max(16));
    let ext = ext_clean;
    let lower_set: HashSet<String> = existing_names.iter().map(|s| s.to_lowercase()).collect();

    let fmt_plain = |b: &str| {
        if ext.is_empty() { b.to_string() } else { format!("{b}.{ext}") }
    };
    let fmt_num = |n: u32| {
        if ext.is_empty() { format!("{clean} ({n})") } else { format!("{clean} ({n}).{ext}") }
    };

    let plain_name = fmt_plain(&clean);
    let has_plain = lower_set.contains(&plain_name.to_lowercase());
    let has_one = lower_set.contains(&fmt_num(1).to_lowercase());

    let prefix_l = format!("{} (", clean.to_lowercase());
    let suffix_l = if ext.is_empty() { ")".to_string() } else { format!(").{ext}") };
    let mut highest_num: u32 = if has_one { 1 } else { 0 };
    for name in &lower_set {
        if let Some(rest) = name.strip_prefix(&prefix_l).and_then(|s| s.strip_suffix(&suffix_l)) {
            if let Ok(n) = rest.parse::<u32>() {
                if n > highest_num {
                    highest_num = n;
                }
            }
        }
    }

    if !has_plain && highest_num == 0 {
        return DuplicatePlan {
            target_filename: plain_name,
            show_rename_checkbox: false,
            rename_existing_to: None,
        };
    }

    if has_plain && highest_num == 0 {
        let rename_to = if rename_existing_to_1 && can_rename_existing {
            Some(fmt_num(1))
        } else {
            None
        };
        return DuplicatePlan {
            target_filename: fmt_num(2),
            show_rename_checkbox: true,
            rename_existing_to: rename_to,
        };
    }

    let mut next = highest_num.saturating_add(1).max(2);
    while lower_set.contains(&fmt_num(next).to_lowercase()) {
        next = next.saturating_add(1);
    }
    DuplicatePlan {
        target_filename: fmt_num(next),
        show_rename_checkbox: false,
        rename_existing_to: None,
    }
}
