use crate::model::{MediaInfo, TrackKind};

pub fn normalize_container_format(
    raw_short: &str,
    raw_long: &str,
    file_name: &str,
) -> (String, String) {
    let ext = file_name
        .rsplit('.')
        .next()
        .filter(|_| file_name.contains('.'))
        .unwrap_or("")
        .to_lowercase();

    if raw_short.contains("matroska") {
        return match ext.as_str() {
            "webm" => ("WebM".to_string(), "WebM".to_string()),
            "mka" => ("MKA".to_string(), "Matroska Audio".to_string()),
            "mks" => ("MKS".to_string(), "Matroska Subtitles".to_string()),
            _ => ("MKV".to_string(), "Matroska Video".to_string()),
        };
    }

    if raw_short.starts_with("mov,mp4") || raw_short == "mp4" || raw_short == "mov" {
        return match ext.as_str() {
            "mov" => ("MOV".to_string(), "QuickTime Movie".to_string()),
            "m4a" => ("M4A".to_string(), "MPEG-4 Audio".to_string()),
            "m4v" => ("M4V".to_string(), "MPEG-4 Video".to_string()),
            "3gp" => ("3GP".to_string(), "3GPP Media".to_string()),
            "3g2" => ("3G2".to_string(), "3GPP2 Media".to_string()),
            _ => ("MP4".to_string(), "MPEG-4".to_string()),
        };
    }

    let primary = raw_short
        .split(',')
        .next()
        .unwrap_or(raw_short)
        .to_uppercase();
    let long = if raw_long.is_empty() {
        primary.clone()
    } else {
        raw_long.to_string()
    };
    (primary, long)
}

pub fn format_duration(duration_us: i64) -> String {
    if duration_us <= 0 {
        return "00:00:00".to_string();
    }
    let total_secs = duration_us / 1_000_000;
    let h = total_secs / 3600;
    let m = (total_secs % 3600) / 60;
    let s = total_secs % 60;
    format!("{h:02}:{m:02}:{s:02}")
}

pub fn format_bytes(bytes: i64) -> String {
    if bytes <= 0 {
        return "0 B".to_string();
    }
    const KB: f64 = 1024.0;
    const MB: f64 = KB * 1024.0;
    const GB: f64 = MB * 1024.0;
    let b = bytes as f64;
    if b >= GB {
        format!("{:.2} GB", b / GB)
    } else if b >= MB {
        format!("{:.2} MB", b / MB)
    } else if b >= KB {
        format!("{:.1} KB", b / KB)
    } else {
        format!("{bytes} B")
    }
}

pub fn format_bitrate(bps: i64) -> String {
    if bps <= 0 {
        return "N/A".to_string();
    }
    let val = bps as f64;
    if val >= 1_000_000.0 {
        format!("{:.2} Mb/s", val / 1_000_000.0)
    } else {
        format!("{:.0} kb/s", val / 1_000.0)
    }
}

pub fn format_mediainfo_report(
    info: &MediaInfo,
    full_path: Option<&str>,
    hide_folder_path: bool,
) -> String {
    let mut lines = Vec::new();
    lines.push("General".to_string());
    if !hide_folder_path {
        if let Some(p) = full_path {
            lines.push(format!("Complete name : {p}"));
        }
    }
    lines.push(format!("File name     : {}", info.file_name));
    lines.push(format!(
        "Format        : {} ({})",
        info.format_name, info.format_long_name
    ));
    lines.push(format!("File size     : {}", format_bytes(info.file_size)));
    lines.push(format!(
        "Duration      : {}",
        format_duration(info.duration_us)
    ));
    lines.push(format!(
        "Overall rate  : {}",
        format_bitrate(info.overall_bitrate)
    ));
    if info.chapter_count > 0 {
        lines.push(format!("Chapters      : {}", info.chapter_count));
    }
    if info.attachment_count > 0 {
        lines.push(format!("Attachments   : {}", info.attachment_count));
    }

    for tr in &info.tracks {
        match tr.kind {
            TrackKind::Video => {
                lines.push(String::new());
                lines.push(format!("Video #{}", tr.stream_index));
                lines.push(format!("Codec         : {}", tr.codec_name.to_uppercase()));
                lines.push(format!("Resolution    : {}x{}", tr.width, tr.height));
                if tr.fps > 0.0 {
                    lines.push(format!("Frame rate    : {:.3} fps", tr.fps));
                }
                lines.push(format!(
                    "Bit depth     : {}-bit ({})",
                    tr.bit_depth, tr.hdr_type
                ));
                if tr.rotation != 0 {
                    lines.push(format!("Rotation      : {} deg", tr.rotation));
                }
            }
            TrackKind::Audio => {
                lines.push(String::new());
                lines.push(format!("Audio #{}", tr.stream_index));
                lines.push(format!("Codec         : {}", tr.codec_name.to_uppercase()));
                lines.push(format!(
                    "Channels      : {} ({})",
                    tr.channels, tr.channel_layout
                ));
                lines.push(format!("Sample rate   : {} Hz", tr.sample_rate));
                lines.push(format!("Language      : {}", tr.language));
                if !tr.title.is_empty() {
                    lines.push(format!("Title         : {}", tr.title));
                }
            }
            TrackKind::Subtitle => {
                lines.push(String::new());
                lines.push(format!("Subtitle #{}", tr.stream_index));
                lines.push(format!("Codec         : {}", tr.codec_name.to_uppercase()));
                lines.push(format!("Language      : {}", tr.language));
                lines.push(format!(
                    "Type          : {}",
                    if tr.is_bitmap_subtitle {
                        "Bitmap"
                    } else {
                        "Text"
                    }
                ));
                if !tr.title.is_empty() {
                    lines.push(format!("Title         : {}", tr.title));
                }
            }
            _ => {}
        }
    }

    lines.join("\n")
}
