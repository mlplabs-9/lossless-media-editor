use crate::model::{
    ContainerCompatStatus, ContainerOption, DuplicatePlan, MediaInfo, MergeClipCheck,
    MergeCompatibility, OutputFolder, OutputPlan, RemuxCompatibility, TrackInfo, TrackKind,
};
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
        "h264"
            | "hevc"
            | "av1"
            | "mpeg4"
            | "vp9"
            | "aac"
            | "mp3"
            | "ac3"
            | "eac3"
            | "opus"
            | "flac"
            | "alac"
            | "mov_text"
    )
}

fn is_mov_compatible(track: &TrackInfo) -> bool {
    if track.codec_name.starts_with("pcm_") {
        return true;
    }
    matches!(
        track.codec_name.as_str(),
        "h264" | "hevc" | "av1" | "mpeg4" | "aac" | "mp3" | "ac3" | "eac3" | "alac" | "mov_text"
    )
}

fn is_webm_compatible(track: &TrackInfo) -> bool {
    matches!(
        track.codec_name.as_str(),
        "vp8" | "vp9" | "av1" | "opus" | "vorbis" | "webvtt"
    )
}

fn is_m4a_compatible(track: &TrackInfo) -> bool {
    if track.kind != TrackKind::Audio {
        return false;
    }
    matches!(
        track.codec_name.as_str(),
        "aac" | "alac" | "mp3" | "ac3" | "eac3" | "flac" | "opus"
    )
}

fn is_mka_compatible(track: &TrackInfo) -> bool {
    matches!(track.kind, TrackKind::Audio | TrackKind::Subtitle)
}

pub fn is_track_compatible_with_container(track: &TrackInfo, container_id: &str) -> bool {
    match container_id
        .trim()
        .trim_start_matches('.')
        .to_lowercase()
        .as_str()
    {
        "" | "auto" | "mkv" => true,
        "mka" => is_mka_compatible(track),
        "mp4" => is_mp4_compatible(track),
        "mov" => is_mov_compatible(track),
        "webm" => is_webm_compatible(track),
        "m4a" => is_m4a_compatible(track),
        "mks" => track.kind == TrackKind::Subtitle,
        "srt" | "ass" | "vtt" | "sup" | "wav" | "mp3" | "flac" | "opus" | "ogg" => true,
        _ => false,
    }
}

fn container_spec(container_id: &str) -> Option<(&'static str, &'static str, &'static str)> {
    match container_id
        .trim()
        .trim_start_matches('.')
        .to_lowercase()
        .as_str()
    {
        "mkv" => Some(("mkv", "MKV", "matroska")),
        "mp4" => Some(("mp4", "MP4", "mp4")),
        "mov" => Some(("mov", "MOV", "mov")),
        "webm" => Some(("webm", "WebM", "webm")),
        "mka" => Some(("mka", "MKA", "matroska")),
        "m4a" => Some(("m4a", "M4A", "mp4")),
        _ => None,
    }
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
    let safe_stem = if trimmed_stem.is_empty() {
        "output"
    } else {
        &trimmed_stem
    };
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

fn normalize_target_container(target_container: Option<&str>) -> Option<String> {
    let raw = target_container?
        .trim()
        .trim_start_matches('.')
        .to_lowercase();
    if raw.is_empty() || raw == "auto" {
        None
    } else {
        Some(raw)
    }
}

pub fn plan_remux_output(info: &MediaInfo, keep_indices: &[i32]) -> OutputPlan {
    plan_remux_output_with_target(info, keep_indices, None)
}

pub fn plan_remux_output_with_target(
    info: &MediaInfo,
    keep_indices: &[i32],
    target_container: Option<&str>,
) -> OutputPlan {
    plan_mux_output_with_target(info, keep_indices, &[], target_container)
}

pub fn plan_mux_output_with_target(
    info: &MediaInfo,
    keep_indices: &[i32],
    external_tracks: &[TrackInfo],
    target_container: Option<&str>,
) -> OutputPlan {
    let (stem, in_ext) = file_stem_and_ext(&info.file_name);

    let mut kept: Vec<&TrackInfo> = keep_indices
        .iter()
        .filter_map(|idx| info.tracks.iter().find(|t| t.stream_index == *idx))
        .collect();
    kept.extend(external_tracks.iter());

    let has_video = kept.iter().any(|t| t.kind == TrackKind::Video);
    let has_audio = kept.iter().any(|t| t.kind == TrackKind::Audio);
    let has_sub = kept.iter().any(|t| t.kind == TrackKind::Subtitle);

    if let Some(target) = normalize_target_container(target_container) {
        if let Some((ext, _label, fmt)) = container_spec(&target) {
            let auto_folder = if has_video {
                OutputFolder::Videos
            } else if has_sub && !has_audio {
                OutputFolder::Subtitles
            } else {
                OutputFolder::Audio
            };
            return OutputPlan {
                base_name: build_safe_base(&stem, "_llme", ext),
                extension: ext.to_string(),
                muxer_format: fmt.to_string(),
                auto_folder,
            };
        }
    }

    let base_name = build_safe_base(&stem, "_llme", "mkv");

    if has_video {
        let (ext, fmt) = if in_ext == "mp4" && kept.iter().all(|t| is_mp4_compatible(t)) {
            ("mp4", "mp4")
        } else if in_ext == "mov" && kept.iter().all(|t| is_mov_compatible(t)) {
            ("mov", "mov")
        } else if in_ext == "webm" && kept.iter().all(|t| is_webm_compatible(t)) {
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

pub fn evaluate_remux_compatibility(
    info: &MediaInfo,
    keep_indices: &[i32],
    target_container: Option<&str>,
) -> RemuxCompatibility {
    evaluate_mux_compatibility(info, keep_indices, &[], target_container)
}

fn evaluate_combined_for_container(
    primary_tracks: &[&TrackInfo],
    external_tracks: &[TrackInfo],
    container_id: &str,
) -> (ContainerCompatStatus, Vec<i32>, Vec<u32>) {
    let incompat_primary: Vec<i32> = primary_tracks
        .iter()
        .filter(|t| !is_track_compatible_with_container(t, container_id))
        .map(|t| t.stream_index)
        .collect();
    let incompat_ext: Vec<u32> = external_tracks
        .iter()
        .enumerate()
        .filter(|(_, t)| !is_track_compatible_with_container(t, container_id))
        .map(|(i, _)| i as u32)
        .collect();

    if incompat_primary.is_empty() && incompat_ext.is_empty() {
        return (
            ContainerCompatStatus::Compatible,
            incompat_primary,
            incompat_ext,
        );
    }

    let total_count = primary_tracks.len() + external_tracks.len();
    let compat_count = total_count.saturating_sub(incompat_primary.len() + incompat_ext.len());
    let has_video = primary_tracks.iter().any(|t| t.kind == TrackKind::Video)
        || external_tracks.iter().any(|t| t.kind == TrackKind::Video);
    let has_compat_video = primary_tracks
        .iter()
        .any(|t| t.kind == TrackKind::Video && is_track_compatible_with_container(t, container_id))
        || external_tracks.iter().any(|t| {
            t.kind == TrackKind::Video && is_track_compatible_with_container(t, container_id)
        });

    let status = if compat_count == 0 || (has_video && !has_compat_video) {
        ContainerCompatStatus::Blocked
    } else {
        ContainerCompatStatus::Partial
    };

    (status, incompat_primary, incompat_ext)
}

pub fn evaluate_mux_compatibility(
    info: &MediaInfo,
    keep_indices: &[i32],
    external_tracks: &[TrackInfo],
    target_container: Option<&str>,
) -> RemuxCompatibility {
    let (_, in_ext) = file_stem_and_ext(&info.file_name);
    let kept_primary: Vec<&TrackInfo> = keep_indices
        .iter()
        .filter_map(|idx| info.tracks.iter().find(|t| t.stream_index == *idx))
        .collect();

    let selectable: Vec<&TrackInfo> = info
        .tracks
        .iter()
        .filter(|t| {
            matches!(
                t.kind,
                TrackKind::Video | TrackKind::Audio | TrackKind::Subtitle
            )
        })
        .collect();

    let check_primary: &[&TrackInfo] = if kept_primary.is_empty() && external_tracks.is_empty() {
        &selectable
    } else {
        &kept_primary
    };

    let has_video = check_primary.iter().any(|t| t.kind == TrackKind::Video)
        || external_tracks.iter().any(|t| t.kind == TrackKind::Video);
    let candidate_ids: &[&str] = if has_video {
        &["mkv", "mp4", "mov", "webm"]
    } else {
        &["mka", "m4a", "webm"]
    };

    let options: Vec<ContainerOption> = candidate_ids
        .iter()
        .filter_map(|cid| {
            let (id, label, fmt) = container_spec(cid)?;
            let (status, incompatible_indices, incompatible_external_positions) =
                evaluate_combined_for_container(check_primary, external_tracks, id);
            Some(ContainerOption {
                container_id: id.to_string(),
                label: label.to_string(),
                muxer_format: fmt.to_string(),
                status,
                incompatible_indices,
                incompatible_external_positions,
            })
        })
        .collect();

    let plan = plan_mux_output_with_target(info, keep_indices, external_tracks, target_container);
    let (status, incompatible_indices, incompatible_external_positions) =
        evaluate_combined_for_container(&kept_primary, external_tracks, &plan.extension);
    let is_same_as_source = !in_ext.is_empty() && plan.extension.eq_ignore_ascii_case(&in_ext);

    RemuxCompatibility {
        effective_container: plan.extension,
        effective_muxer_format: plan.muxer_format,
        is_same_as_source,
        status,
        incompatible_indices,
        incompatible_external_positions,
        options,
    }
}

pub fn guess_language_from_filename(filename: &str) -> String {
    let (stem, _) = file_stem_and_ext(filename);
    let tokens: Vec<String> = stem
        .split(['.', '_', '-', ' ', '[', ']', '(', ')'])
        .filter(|s| !s.is_empty())
        .map(|s| s.to_lowercase())
        .collect();

    for tok in tokens.iter().rev() {
        let mapped = match tok.as_str() {
            "hin" | "hi" | "hindi" => Some("hin"),
            "eng" | "en" | "english" => Some("eng"),
            "tam" | "ta" | "tamil" => Some("tam"),
            "tel" | "te" | "telugu" => Some("tel"),
            "mal" | "ml" | "malayalam" => Some("mal"),
            "kan" | "kn" | "kannada" => Some("kan"),
            "ben" | "bn" | "bengali" => Some("ben"),
            "mar" | "mr" | "marathi" => Some("mar"),
            "guj" | "gu" | "gujarati" => Some("guj"),
            "pan" | "pa" | "punjabi" => Some("pan"),
            "urd" | "ur" | "urdu" => Some("urd"),
            "jpn" | "ja" | "japanese" => Some("jpn"),
            "kor" | "ko" | "korean" => Some("kor"),
            "spa" | "es" | "spanish" => Some("spa"),
            "fre" | "fra" | "fr" | "french" => Some("fre"),
            "ger" | "deu" | "de" | "german" => Some("ger"),
            "chi" | "zho" | "zh" | "chinese" => Some("chi"),
            "ara" | "ar" | "arabic" => Some("ara"),
            "rus" | "ru" | "russian" => Some("rus"),
            _ => None,
        };
        if let Some(code) = mapped {
            return code.to_string();
        }
    }
    "und".to_string()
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
    let ext = extension.trim_start_matches('.').to_lowercase();
    let max_base = 255usize.saturating_sub(ext.len() + 10).max(16);
    let clean = truncate_utf8_bytes(&sanitize_filename(base_name), max_base);
    let safe_base = if clean.is_empty() { "output" } else { &clean };

    let format_name = |suffix: Option<u32>| -> String {
        match (suffix, ext.is_empty()) {
            (None, true) => safe_base.to_string(),
            (None, false) => format!("{safe_base}.{ext}"),
            (Some(n), true) => format!("{safe_base} ({n})"),
            (Some(n), false) => format!("{safe_base} ({n}).{ext}"),
        }
    };

    let plain_lower = format_name(None).to_lowercase();
    let prefix_lower = format!("{} (", safe_base.to_lowercase());
    let suffix_lower = if ext.is_empty() {
        ")".to_string()
    } else {
        format!(").{ext}")
    };

    let mut has_plain = false;
    let mut used_nums = HashSet::<u32>::new();

    for name in existing_names {
        let lower = name.trim().to_lowercase();
        if lower == plain_lower {
            has_plain = true;
            continue;
        }
        if lower.starts_with(&prefix_lower) && lower.ends_with(&suffix_lower) {
            let mid_start = prefix_lower.len();
            let mid_end = lower.len().saturating_sub(suffix_lower.len());
            if mid_start < mid_end {
                if let Ok(n) = lower[mid_start..mid_end].parse::<u32>() {
                    if n >= 1 {
                        used_nums.insert(n);
                    }
                }
            }
        }
    }

    if !has_plain && used_nums.is_empty() {
        return DuplicatePlan {
            target_filename: format_name(None),
            show_rename_checkbox: false,
            rename_existing_to: None,
        };
    }

    if !has_plain {
        let mut next = 1u32;
        while used_nums.contains(&next) {
            next += 1;
        }
        return DuplicatePlan {
            target_filename: format_name(Some(next)),
            show_rename_checkbox: false,
            rename_existing_to: None,
        };
    }

    // Option B universal rule: whenever plain exists, offer renaming it to the lowest free slot >= 1.
    let mut rename_slot = 1u32;
    while used_nums.contains(&rename_slot) {
        rename_slot += 1;
    }

    let rename_to = if can_rename_existing && rename_existing_to_1 {
        used_nums.insert(rename_slot);
        Some(format_name(Some(rename_slot)))
    } else {
        None
    };

    // New file always takes the lowest free slot >= 2 (never (1) while plain exists).
    let mut next = 2u32;
    while used_nums.contains(&next) {
        next += 1;
    }

    DuplicatePlan {
        target_filename: format_name(Some(next)),
        show_rename_checkbox: can_rename_existing,
        rename_existing_to: rename_to,
    }
}

fn mergeable_tracks(info: &MediaInfo) -> Vec<&TrackInfo> {
    info.tracks
        .iter()
        .filter(|t| {
            !t.is_attached_pic
                && matches!(
                    t.kind,
                    TrackKind::Video | TrackKind::Audio | TrackKind::Subtitle
                )
        })
        .collect()
}

pub fn plan_merge_output(base: &MediaInfo, target_container: Option<&str>) -> OutputPlan {
    let keep_indices: Vec<i32> = mergeable_tracks(base)
        .into_iter()
        .map(|t| t.stream_index)
        .collect();
    let mut plan = plan_remux_output_with_target(base, &keep_indices, target_container);
    let raw_stem = plan
        .base_name
        .strip_suffix("_llme")
        .unwrap_or(&plan.base_name);
    plan.base_name = format!("{}_merged", sanitize_filename(raw_stem));
    plan
}

pub fn evaluate_merge_compatibility(
    clips: &[MediaInfo],
    target_container: Option<&str>,
) -> MergeCompatibility {
    if clips.is_empty() {
        return MergeCompatibility {
            is_ready: false,
            effective_container: target_container
                .filter(|s| !s.is_empty())
                .unwrap_or("mkv")
                .to_lowercase(),
            has_video: true,
            total_duration_us: 0,
            total_size_bytes: 0,
            incompatible_count: 0,
            clip_checks: Vec::new(),
        };
    }

    let base = &clips[0];
    let base_tracks = mergeable_tracks(base);
    let base_videos: Vec<&TrackInfo> = base_tracks
        .iter()
        .copied()
        .filter(|t| t.kind == TrackKind::Video)
        .collect();
    let base_audios: Vec<&TrackInfo> = base_tracks
        .iter()
        .copied()
        .filter(|t| t.kind == TrackKind::Audio)
        .collect();
    let has_video = !base_videos.is_empty();

    let plan = plan_merge_output(base, target_container);
    let eff_container = plan.extension;

    let mut total_duration_us = 0i64;
    let mut total_size_bytes = 0i64;
    let mut incompatible_count = 0i32;
    let mut clip_checks = Vec::with_capacity(clips.len());

    for (idx, clip) in clips.iter().enumerate() {
        total_duration_us += clip.duration_us.max(0);
        total_size_bytes += clip.file_size.max(0);

        if idx == 0 {
            let mut base_reasons = Vec::new();
            if base_tracks.is_empty() {
                base_reasons.push("No mergeable video or audio stream found".to_string());
            }
            let ok = base_reasons.is_empty();
            if !ok {
                incompatible_count += 1;
            }
            clip_checks.push(MergeClipCheck {
                clip_index: 0,
                is_compatible: ok,
                reasons: base_reasons,
            });
            continue;
        }

        let cur_tracks = mergeable_tracks(clip);
        let cur_videos: Vec<&TrackInfo> = cur_tracks
            .iter()
            .copied()
            .filter(|t| t.kind == TrackKind::Video)
            .collect();
        let cur_audios: Vec<&TrackInfo> = cur_tracks
            .iter()
            .copied()
            .filter(|t| t.kind == TrackKind::Audio)
            .collect();

        let mut reasons = Vec::new();
        if base_videos.is_empty() != cur_videos.is_empty() {
            if !base_videos.is_empty() {
                reasons.push("Missing video stream (audio-only file)".to_string());
            } else {
                reasons.push("Contains video stream (Base #1 is audio-only)".to_string());
            }
        } else if let (Some(bv), Some(cv)) = (base_videos.first(), cur_videos.first()) {
            if !bv.codec_name.eq_ignore_ascii_case(&cv.codec_name) {
                reasons.push(format!(
                    "Video codec: {} ≠ {}",
                    cv.codec_name.to_uppercase(),
                    bv.codec_name.to_uppercase()
                ));
            }
            if bv.width > 0 && cv.width > 0 && (bv.width != cv.width || bv.height != cv.height) {
                reasons.push(format!(
                    "Resolution: {}×{} ≠ {}×{}",
                    cv.width, cv.height, bv.width, bv.height
                ));
            }
            if bv.fps > 0.0 && cv.fps > 0.0 && (bv.fps - cv.fps).abs() > 0.5 {
                reasons.push(format!("FPS: {:.2} ≠ {:.2}", cv.fps, bv.fps));
            }
            if bv.bit_depth > 0 && cv.bit_depth > 0 && bv.bit_depth != cv.bit_depth {
                reasons.push(format!(
                    "Bit depth: {}-bit ≠ {}-bit",
                    cv.bit_depth, bv.bit_depth
                ));
            }
        }

        if base_audios.is_empty() != cur_audios.is_empty() {
            if !base_audios.is_empty() {
                reasons.push("Missing audio stream".to_string());
            } else {
                reasons.push("Extra audio stream (Base #1 has no audio)".to_string());
            }
        } else if let (Some(ba), Some(ca)) = (base_audios.first(), cur_audios.first()) {
            if !ba.codec_name.eq_ignore_ascii_case(&ca.codec_name) {
                reasons.push(format!(
                    "Audio codec: {} ≠ {}",
                    ca.codec_name.to_uppercase(),
                    ba.codec_name.to_uppercase()
                ));
            }
            if ba.channels > 0 && ca.channels > 0 && ba.channels != ca.channels {
                reasons.push(format!(
                    "Audio channels: {} ch ≠ {} ch",
                    ca.channels, ba.channels
                ));
            }
            if ba.sample_rate > 0 && ca.sample_rate > 0 && ba.sample_rate != ca.sample_rate {
                reasons.push(format!(
                    "Sample rate: {} Hz ≠ {} Hz",
                    ca.sample_rate, ba.sample_rate
                ));
            }
        }

        let is_ok = reasons.is_empty();
        if !is_ok {
            incompatible_count += 1;
        }
        clip_checks.push(MergeClipCheck {
            clip_index: idx as i32,
            is_compatible: is_ok,
            reasons,
        });
    }

    MergeCompatibility {
        is_ready: clips.len() >= 2 && incompatible_count == 0,
        effective_container: eff_container,
        has_video,
        total_duration_us,
        total_size_bytes,
        incompatible_count,
        clip_checks,
    }
}

const ISO_639_1_TO_2: &[(&str, &str)] = &[
    ("hi", "hin"),
    ("en", "eng"),
    ("ta", "tam"),
    ("te", "tel"),
    ("ja", "jpn"),
    ("mr", "mar"),
    ("gu", "guj"),
    ("pa", "pan"),
    ("bn", "ben"),
    ("kn", "kan"),
    ("ml", "mal"),
    ("ur", "urd"),
    ("or", "ori"),
    ("as", "asm"),
    ("sa", "san"),
    ("ks", "kas"),
    ("sd", "snd"),
    ("ne", "nep"),
    ("ko", "kor"),
    ("zh", "zho"),
    ("es", "spa"),
    ("fr", "fra"),
    ("de", "deu"),
    ("it", "ita"),
    ("pt", "por"),
    ("ru", "rus"),
    ("ar", "ara"),
    ("tr", "tur"),
    ("fa", "fas"),
    ("th", "tha"),
    ("vi", "vie"),
    ("id", "ind"),
    ("ms", "msa"),
    ("nl", "nld"),
    ("pl", "pol"),
    ("uk", "ukr"),
    ("sv", "swe"),
    ("no", "nor"),
    ("da", "dan"),
    ("fi", "fin"),
    ("cs", "ces"),
    ("hu", "hun"),
    ("ro", "ron"),
    ("el", "ell"),
    ("he", "heb"),
    ("bg", "bul"),
    ("hr", "hrv"),
    ("sr", "srp"),
    ("sk", "slk"),
    ("si", "sin"),
    ("my", "mya"),
    ("km", "khm"),
    ("sw", "swa"),
    ("af", "afr"),
    ("ca", "cat"),
    ("la", "lat"),
];

pub fn container_requires_iso_639_2(container_or_hint: Option<&str>) -> bool {
    let raw = match container_or_hint {
        Some(s) if !s.trim().is_empty() => s.trim().to_ascii_lowercase(),
        _ => return false,
    };
    let ext = raw.rsplit('.').next().unwrap_or(raw.as_str());
    matches!(ext, "mp4" | "mov" | "m4a" | "m4v" | "ipod" | "3gp" | "3g2")
}

pub fn normalize_language_for_container(lang: &str, container_or_hint: Option<&str>) -> String {
    let clean: String = lang
        .trim()
        .chars()
        .filter(|c| c.is_ascii_alphabetic())
        .map(|c| c.to_ascii_lowercase())
        .take(3)
        .collect();
    if clean.is_empty() {
        return String::new();
    }
    if container_requires_iso_639_2(container_or_hint) && clean.len() == 2 {
        for &(c2, c3) in ISO_639_1_TO_2 {
            if c2 == clean {
                return c3.to_string();
            }
        }
        return "und".to_string();
    }
    clean
}
