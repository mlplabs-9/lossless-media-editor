use std::sync::atomic::{AtomicI32, Ordering};
use std::sync::Arc;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TrackKind {
    Video,
    Audio,
    Subtitle,
    Attachment,
    Data,
    Unknown,
}

#[derive(Debug, Clone, PartialEq)]
pub struct TrackInfo {
    pub stream_index: i32,
    pub kind: TrackKind,
    pub codec_name: String,
    pub codec_long_name: String,
    pub language: String,
    pub title: String,
    pub bitrate: i64,
    pub is_default: bool,
    pub is_forced: bool,
    pub is_attached_pic: bool,
    pub width: i32,
    pub height: i32,
    pub sar_num: i32,
    pub sar_den: i32,
    pub fps: f64,
    pub bit_depth: i32,
    pub hdr_type: String,
    pub rotation: i32,
    pub channels: i32,
    pub channel_layout: String,
    pub sample_rate: i32,
    pub is_bitmap_subtitle: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ChapterInfo {
    pub title: String,
    pub start_us: i64,
    pub end_us: i64,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct KeyframePair {
    pub has_video: bool,
    pub is_exact: bool,
    pub prev_keyframe_us: i64,
    pub next_keyframe_us: i64,
}

#[derive(Debug, Clone, PartialEq)]
pub struct MediaInfo {
    pub file_name: String,
    pub format_name: String,
    pub format_long_name: String,
    pub duration_us: i64,
    pub file_size: i64,
    pub overall_bitrate: i64,
    pub chapter_count: i32,
    pub attachment_count: i32,
    pub tracks: Vec<TrackInfo>,
    pub chapters: Vec<ChapterInfo>,
}

impl MediaInfo {
    pub fn video_count(&self) -> usize {
        self.tracks
            .iter()
            .filter(|t| t.kind == TrackKind::Video)
            .count()
    }
    pub fn audio_count(&self) -> usize {
        self.tracks
            .iter()
            .filter(|t| t.kind == TrackKind::Audio)
            .count()
    }
    pub fn subtitle_count(&self) -> usize {
        self.tracks
            .iter()
            .filter(|t| t.kind == TrackKind::Subtitle)
            .count()
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum OutputFolder {
    Videos,
    Audio,
    Subtitles,
    Manual,
}

impl OutputFolder {
    pub fn dir_name(self) -> &'static str {
        match self {
            Self::Videos => "Videos",
            Self::Audio => "Audio",
            Self::Subtitles => "Subtitles",
            Self::Manual => "Manual",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OutputPlan {
    pub base_name: String,
    pub extension: String,
    pub muxer_format: String,
    pub auto_folder: OutputFolder,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ContainerCompatStatus {
    Compatible,
    Partial,
    Blocked,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ContainerOption {
    pub container_id: String,
    pub label: String,
    pub muxer_format: String,
    pub status: ContainerCompatStatus,
    pub incompatible_indices: Vec<i32>,
    pub incompatible_external_positions: Vec<u32>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemuxCompatibility {
    pub effective_container: String,
    pub effective_muxer_format: String,
    pub is_same_as_source: bool,
    pub status: ContainerCompatStatus,
    pub incompatible_indices: Vec<i32>,
    pub incompatible_external_positions: Vec<u32>,
    pub options: Vec<ContainerOption>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DuplicatePlan {
    pub target_filename: String,
    pub show_rename_checkbox: bool,
    pub rename_existing_to: Option<String>,
}

#[derive(Debug, Clone, Copy, Default, PartialEq)]
pub struct ProgressUpdate {
    pub progress_pct: f64,
    pub bytes_written: u64,
    pub packets_copied: u64,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct RemuxStats {
    pub bytes_written: u64,
    pub packets_copied: u64,
}

#[derive(Debug, Clone, Default)]
pub struct CancelToken {
    flag: Arc<AtomicI32>,
}

impl CancelToken {
    pub fn new() -> Self {
        Self {
            flag: Arc::new(AtomicI32::new(0)),
        }
    }
    pub fn cancel(&self) {
        self.flag.store(1, Ordering::SeqCst);
    }
    pub fn is_cancelled(&self) -> bool {
        self.flag.load(Ordering::SeqCst) != 0
    }
    pub(crate) fn as_ptr(&self) -> *const i32 {
        self.flag.as_ptr() as *const i32
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct ExternalTrackMuxSpec {
    pub stream_index: i32,
    pub delay_ms: i64,
    pub ts_scale: f64,
    pub clamp_duration_us: i64,
    pub title: Option<String>,
    pub language: Option<String>,
    pub set_default: Option<bool>,
    pub set_forced: Option<bool>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct ExternalSourceMuxInput {
    pub input_fd: i32,
    pub input_hint: String,
    pub tracks: Vec<ExternalTrackMuxSpec>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MergeClipInput {
    pub input_fd: i32,
    pub input_hint: String,
    pub chapter_title: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MergeClipCheck {
    pub clip_index: i32,
    pub is_compatible: bool,
    pub reasons: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MergeCompatibility {
    pub is_ready: bool,
    pub effective_container: String,
    pub has_video: bool,
    pub total_duration_us: i64,
    pub total_size_bytes: i64,
    pub incompatible_count: i32,
    pub clip_checks: Vec<MergeClipCheck>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TrackMetaOverride {
    pub stream_index: i32,
    pub title: Option<String>,
    pub language: Option<String>,
    pub set_default: Option<bool>,
    pub set_forced: Option<bool>,
}
