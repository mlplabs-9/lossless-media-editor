use llme_core::{
    CancelToken, ChapterInfo, ContainerCompatStatus, ContainerOption, DuplicatePlan,
    ExternalSourceMuxInput, ExternalTrackMuxSpec, KeyframePair, LlmeError, MediaInfo,
    MergeClipCheck, MergeClipInput, MergeCompatibility, MergeRequest, MuxRequest, OutputFolder,
    OutputPlan, ProgressUpdate, RemuxCompatibility, RemuxRequest, RemuxStats, TrackInfo, TrackKind,
    TrackMetaOverride,
};
use std::sync::Arc;

uniffi::setup_scaffolding!();

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum FfiLlmeError {
    #[error("Invalid argument: {msg}")]
    InvalidArgument { msg: String },
    #[error("Invalid or corrupted media file: {msg}")]
    InvalidMedia { msg: String },
    #[error("Unsupported track/container combination: {msg}")]
    UnsupportedContainer { msg: String },
    #[error("Operation cancelled by user")]
    Cancelled,
    #[error("Not enough storage space: {msg}")]
    NotEnoughSpace { msg: String },
    #[error("File I/O error: {msg}")]
    IoError { msg: String },
    #[error("Media engine error: {msg}")]
    EngineError { msg: String },
}

impl From<LlmeError> for FfiLlmeError {
    fn from(e: LlmeError) -> Self {
        match e {
            LlmeError::InvalidArgument(msg) => Self::InvalidArgument { msg },
            LlmeError::InvalidMedia(msg) => Self::InvalidMedia { msg },
            LlmeError::UnsupportedContainer(msg) => Self::UnsupportedContainer { msg },
            LlmeError::Cancelled => Self::Cancelled,
            LlmeError::NotEnoughSpace(msg) => Self::NotEnoughSpace { msg },
            LlmeError::IoError(msg) => Self::IoError { msg },
            LlmeError::EngineError(msg) => Self::EngineError { msg },
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiTrackKind {
    Video,
    Audio,
    Subtitle,
    Attachment,
    Data,
    Unknown,
}

impl From<TrackKind> for FfiTrackKind {
    fn from(k: TrackKind) -> Self {
        match k {
            TrackKind::Video => Self::Video,
            TrackKind::Audio => Self::Audio,
            TrackKind::Subtitle => Self::Subtitle,
            TrackKind::Attachment => Self::Attachment,
            TrackKind::Data => Self::Data,
            TrackKind::Unknown => Self::Unknown,
        }
    }
}

impl From<FfiTrackKind> for TrackKind {
    fn from(k: FfiTrackKind) -> Self {
        match k {
            FfiTrackKind::Video => Self::Video,
            FfiTrackKind::Audio => Self::Audio,
            FfiTrackKind::Subtitle => Self::Subtitle,
            FfiTrackKind::Attachment => Self::Attachment,
            FfiTrackKind::Data => Self::Data,
            FfiTrackKind::Unknown => Self::Unknown,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiTrackInfo {
    pub stream_index: i32,
    pub kind: FfiTrackKind,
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

impl From<TrackInfo> for FfiTrackInfo {
    fn from(t: TrackInfo) -> Self {
        Self {
            stream_index: t.stream_index,
            kind: t.kind.into(),
            codec_name: t.codec_name,
            codec_long_name: t.codec_long_name,
            language: t.language,
            title: t.title,
            bitrate: t.bitrate,
            is_default: t.is_default,
            is_forced: t.is_forced,
            is_attached_pic: t.is_attached_pic,
            width: t.width,
            height: t.height,
            sar_num: t.sar_num,
            sar_den: t.sar_den,
            fps: t.fps,
            bit_depth: t.bit_depth,
            hdr_type: t.hdr_type,
            rotation: t.rotation,
            channels: t.channels,
            channel_layout: t.channel_layout,
            sample_rate: t.sample_rate,
            is_bitmap_subtitle: t.is_bitmap_subtitle,
        }
    }
}

impl From<FfiTrackInfo> for TrackInfo {
    fn from(t: FfiTrackInfo) -> Self {
        Self {
            stream_index: t.stream_index,
            kind: t.kind.into(),
            codec_name: t.codec_name,
            codec_long_name: t.codec_long_name,
            language: t.language,
            title: t.title,
            bitrate: t.bitrate,
            is_default: t.is_default,
            is_forced: t.is_forced,
            is_attached_pic: t.is_attached_pic,
            width: t.width,
            height: t.height,
            sar_num: t.sar_num,
            sar_den: t.sar_den,
            fps: t.fps,
            bit_depth: t.bit_depth,
            hdr_type: t.hdr_type,
            rotation: t.rotation,
            channels: t.channels,
            channel_layout: t.channel_layout,
            sample_rate: t.sample_rate,
            is_bitmap_subtitle: t.is_bitmap_subtitle,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiChapterInfo {
    pub title: String,
    pub start_us: i64,
    pub end_us: i64,
}

impl From<ChapterInfo> for FfiChapterInfo {
    fn from(c: ChapterInfo) -> Self {
        Self {
            title: c.title,
            start_us: c.start_us,
            end_us: c.end_us,
        }
    }
}

impl From<FfiChapterInfo> for ChapterInfo {
    fn from(c: FfiChapterInfo) -> Self {
        Self {
            title: c.title,
            start_us: c.start_us,
            end_us: c.end_us,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiKeyframePair {
    pub has_video: bool,
    pub is_exact: bool,
    pub prev_keyframe_us: i64,
    pub next_keyframe_us: i64,
}

impl From<KeyframePair> for FfiKeyframePair {
    fn from(k: KeyframePair) -> Self {
        Self {
            has_video: k.has_video,
            is_exact: k.is_exact,
            prev_keyframe_us: k.prev_keyframe_us,
            next_keyframe_us: k.next_keyframe_us,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiMediaInfo {
    pub file_name: String,
    pub format_name: String,
    pub format_long_name: String,
    pub duration_us: i64,
    pub file_size: i64,
    pub overall_bitrate: i64,
    pub chapter_count: i32,
    pub attachment_count: i32,
    pub tracks: Vec<FfiTrackInfo>,
    pub chapters: Vec<FfiChapterInfo>,
}

impl From<MediaInfo> for FfiMediaInfo {
    fn from(m: MediaInfo) -> Self {
        Self {
            file_name: m.file_name,
            format_name: m.format_name,
            format_long_name: m.format_long_name,
            duration_us: m.duration_us,
            file_size: m.file_size,
            overall_bitrate: m.overall_bitrate,
            chapter_count: m.chapter_count,
            attachment_count: m.attachment_count,
            tracks: m.tracks.into_iter().map(Into::into).collect(),
            chapters: m.chapters.into_iter().map(Into::into).collect(),
        }
    }
}

impl From<FfiMediaInfo> for MediaInfo {
    fn from(m: FfiMediaInfo) -> Self {
        Self {
            file_name: m.file_name,
            format_name: m.format_name,
            format_long_name: m.format_long_name,
            duration_us: m.duration_us,
            file_size: m.file_size,
            overall_bitrate: m.overall_bitrate,
            chapter_count: m.chapter_count,
            attachment_count: m.attachment_count,
            tracks: m.tracks.into_iter().map(Into::into).collect(),
            chapters: m.chapters.into_iter().map(Into::into).collect(),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiOutputFolder {
    Videos,
    Audio,
    Subtitles,
    Manual,
}

impl From<OutputFolder> for FfiOutputFolder {
    fn from(f: OutputFolder) -> Self {
        match f {
            OutputFolder::Videos => Self::Videos,
            OutputFolder::Audio => Self::Audio,
            OutputFolder::Subtitles => Self::Subtitles,
            OutputFolder::Manual => Self::Manual,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiOutputPlan {
    pub base_name: String,
    pub extension: String,
    pub muxer_format: String,
    pub auto_folder: FfiOutputFolder,
}

impl From<OutputPlan> for FfiOutputPlan {
    fn from(p: OutputPlan) -> Self {
        Self {
            base_name: p.base_name,
            extension: p.extension,
            muxer_format: p.muxer_format,
            auto_folder: p.auto_folder.into(),
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiDuplicatePlan {
    pub target_filename: String,
    pub show_rename_checkbox: bool,
    pub rename_existing_to: Option<String>,
}

impl From<DuplicatePlan> for FfiDuplicatePlan {
    fn from(p: DuplicatePlan) -> Self {
        Self {
            target_filename: p.target_filename,
            show_rename_checkbox: p.show_rename_checkbox,
            rename_existing_to: p.rename_existing_to,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiTrackMetaOverride {
    pub stream_index: i32,
    pub title: Option<String>,
    pub language: Option<String>,
    pub set_default: Option<bool>,
    pub set_forced: Option<bool>,
}

impl From<FfiTrackMetaOverride> for TrackMetaOverride {
    fn from(o: FfiTrackMetaOverride) -> Self {
        Self {
            stream_index: o.stream_index,
            title: o.title,
            language: o.language,
            set_default: o.set_default,
            set_forced: o.set_forced,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiRemuxRequest {
    pub input_fd: i32,
    pub input_hint: String,
    pub output_fd: i32,
    pub output_format: Option<String>,
    pub output_hint: String,
    pub keep_indices: Vec<i32>,
    pub track_overrides: Vec<FfiTrackMetaOverride>,
}

#[derive(Debug, Clone, Copy, uniffi::Record)]
pub struct FfiProgressUpdate {
    pub progress_pct: f64,
    pub bytes_written: u64,
    pub packets_copied: u64,
}

impl From<ProgressUpdate> for FfiProgressUpdate {
    fn from(p: ProgressUpdate) -> Self {
        Self {
            progress_pct: p.progress_pct,
            bytes_written: p.bytes_written,
            packets_copied: p.packets_copied,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Record)]
pub struct FfiRemuxStats {
    pub bytes_written: u64,
    pub packets_copied: u64,
}

impl From<RemuxStats> for FfiRemuxStats {
    fn from(s: RemuxStats) -> Self {
        Self {
            bytes_written: s.bytes_written,
            packets_copied: s.packets_copied,
        }
    }
}

#[uniffi::export(callback_interface)]
pub trait LlmeProgressCallback: Send + Sync {
    fn on_progress(&self, update: FfiProgressUpdate);
}

#[derive(uniffi::Object)]
pub struct LlmeCancelHandle {
    inner: CancelToken,
}

#[uniffi::export]
impl LlmeCancelHandle {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self {
            inner: CancelToken::new(),
        })
    }

    pub fn cancel(&self) {
        self.inner.cancel();
    }

    pub fn is_cancelled(&self) -> bool {
        self.inner.is_cancelled()
    }
}

#[uniffi::export]
pub fn llme_engine_version() -> String {
    format!(
        "{} (FFmpeg {})",
        env!("CARGO_PKG_VERSION"),
        llme_core::ffmpeg_version()
    )
}

#[uniffi::export]
pub fn llme_inspect_fd(input_fd: i32, filename_hint: String) -> Result<FfiMediaInfo, FfiLlmeError> {
    llme_core::inspect_fd(input_fd, &filename_hint)
        .map(Into::into)
        .map_err(Into::into)
}

#[uniffi::export]
pub fn llme_remux_fd(
    req: FfiRemuxRequest,
    cancel: Option<Arc<LlmeCancelHandle>>,
    callback: Option<Box<dyn LlmeProgressCallback>>,
) -> Result<FfiRemuxStats, FfiLlmeError> {
    let core_overrides: Vec<TrackMetaOverride> =
        req.track_overrides.into_iter().map(Into::into).collect();
    let core_req = RemuxRequest {
        input_fd: req.input_fd,
        input_hint: &req.input_hint,
        output_fd: req.output_fd,
        output_format: req.output_format.as_deref(),
        output_hint: &req.output_hint,
        keep_indices: &req.keep_indices,
        track_overrides: &core_overrides,
    };
    let token_ref = cancel.as_deref().map(|c| &c.inner);

    llme_core::remux_fd(&core_req, token_ref, |upd| {
        if let Some(ref cb) = callback {
            cb.on_progress(upd.into());
        }
    })
    .map(Into::into)
    .map_err(Into::into)
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiContainerCompatStatus {
    Compatible,
    Partial,
    Blocked,
}

impl From<ContainerCompatStatus> for FfiContainerCompatStatus {
    fn from(s: ContainerCompatStatus) -> Self {
        match s {
            ContainerCompatStatus::Compatible => Self::Compatible,
            ContainerCompatStatus::Partial => Self::Partial,
            ContainerCompatStatus::Blocked => Self::Blocked,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiContainerOption {
    pub container_id: String,
    pub label: String,
    pub muxer_format: String,
    pub status: FfiContainerCompatStatus,
    pub incompatible_indices: Vec<i32>,
    pub incompatible_external_positions: Vec<u32>,
}

impl From<ContainerOption> for FfiContainerOption {
    fn from(o: ContainerOption) -> Self {
        Self {
            container_id: o.container_id,
            label: o.label,
            muxer_format: o.muxer_format,
            status: o.status.into(),
            incompatible_indices: o.incompatible_indices,
            incompatible_external_positions: o.incompatible_external_positions,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiRemuxCompatibility {
    pub effective_container: String,
    pub effective_muxer_format: String,
    pub is_same_as_source: bool,
    pub status: FfiContainerCompatStatus,
    pub incompatible_indices: Vec<i32>,
    pub incompatible_external_positions: Vec<u32>,
    pub options: Vec<FfiContainerOption>,
}

impl From<RemuxCompatibility> for FfiRemuxCompatibility {
    fn from(r: RemuxCompatibility) -> Self {
        Self {
            effective_container: r.effective_container,
            effective_muxer_format: r.effective_muxer_format,
            is_same_as_source: r.is_same_as_source,
            status: r.status.into(),
            incompatible_indices: r.incompatible_indices,
            incompatible_external_positions: r.incompatible_external_positions,
            options: r.options.into_iter().map(Into::into).collect(),
        }
    }
}

#[uniffi::export]
pub fn llme_plan_remux_output(info: FfiMediaInfo, keep_indices: Vec<i32>) -> FfiOutputPlan {
    let core_info: MediaInfo = info.into();
    llme_core::plan_remux_output(&core_info, &keep_indices).into()
}

#[uniffi::export]
pub fn llme_plan_remux_output_with_target(
    info: FfiMediaInfo,
    keep_indices: Vec<i32>,
    target_container: Option<String>,
) -> FfiOutputPlan {
    let core_info: MediaInfo = info.into();
    llme_core::plan_remux_output_with_target(&core_info, &keep_indices, target_container.as_deref())
        .into()
}

#[uniffi::export]
pub fn llme_evaluate_remux_compatibility(
    info: FfiMediaInfo,
    keep_indices: Vec<i32>,
    target_container: Option<String>,
) -> FfiRemuxCompatibility {
    let core_info: MediaInfo = info.into();
    llme_core::evaluate_remux_compatibility(&core_info, &keep_indices, target_container.as_deref())
        .into()
}

#[uniffi::export]
pub fn llme_plan_extract_output(info: FfiMediaInfo, track: FfiTrackInfo) -> FfiOutputPlan {
    let core_info: MediaInfo = info.into();
    let core_track: TrackInfo = track.into();
    llme_core::plan_extract_output(&core_info, &core_track).into()
}

#[uniffi::export]
pub fn llme_resolve_duplicate_name(
    existing_names: Vec<String>,
    base_name: String,
    extension: String,
    rename_existing_to_1: bool,
    can_rename_existing: bool,
) -> FfiDuplicatePlan {
    llme_core::resolve_duplicate_name(
        &existing_names,
        &base_name,
        &extension,
        rename_existing_to_1,
        can_rename_existing,
    )
    .into()
}

#[uniffi::export]
pub fn llme_format_mediainfo_report(
    info: FfiMediaInfo,
    full_path: Option<String>,
    hide_folder_path: bool,
) -> String {
    let core_info: MediaInfo = info.into();
    llme_core::format_mediainfo_report(&core_info, full_path.as_deref(), hide_folder_path)
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiExternalTrackSpec {
    pub stream_index: i32,
    pub delay_ms: i64,
    pub ts_scale: f64,
    pub clamp_duration_us: i64,
    pub title: Option<String>,
    pub language: Option<String>,
    pub set_default: Option<bool>,
    pub set_forced: Option<bool>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiExternalInput {
    pub input_fd: i32,
    pub input_hint: String,
    pub tracks: Vec<FfiExternalTrackSpec>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiMuxRequest {
    pub primary_fd: i32,
    pub primary_hint: String,
    pub keep_indices: Vec<i32>,
    pub primary_overrides: Vec<FfiTrackMetaOverride>,
    pub external_inputs: Vec<FfiExternalInput>,
    pub output_fd: i32,
    pub output_format: Option<String>,
    pub output_hint: String,
}

#[uniffi::export]
pub fn llme_mux_fds(
    req: FfiMuxRequest,
    cancel: Option<Arc<LlmeCancelHandle>>,
    callback: Option<Box<dyn LlmeProgressCallback>>,
) -> Result<FfiRemuxStats, FfiLlmeError> {
    let ext_inputs: Vec<ExternalSourceMuxInput> = req
        .external_inputs
        .into_iter()
        .map(|src| ExternalSourceMuxInput {
            input_fd: src.input_fd,
            input_hint: src.input_hint,
            tracks: src
                .tracks
                .into_iter()
                .map(|t| ExternalTrackMuxSpec {
                    stream_index: t.stream_index,
                    delay_ms: t.delay_ms,
                    ts_scale: t.ts_scale,
                    clamp_duration_us: t.clamp_duration_us,
                    title: t.title,
                    language: t.language,
                    set_default: t.set_default,
                    set_forced: t.set_forced,
                })
                .collect(),
        })
        .collect();

    let prim_overrides: Vec<TrackMetaOverride> =
        req.primary_overrides.into_iter().map(Into::into).collect();
    let core_req = MuxRequest {
        primary_fd: req.primary_fd,
        primary_hint: &req.primary_hint,
        keep_indices: &req.keep_indices,
        primary_overrides: &prim_overrides,
        external_inputs: &ext_inputs,
        output_fd: req.output_fd,
        output_format: req.output_format.as_deref(),
        output_hint: &req.output_hint,
    };
    let token_ref = cancel.as_deref().map(|c| &c.inner);

    llme_core::mux_fds(&core_req, token_ref, |upd| {
        if let Some(ref cb) = callback {
            cb.on_progress(upd.into());
        }
    })
    .map(Into::into)
    .map_err(Into::into)
}

#[uniffi::export]
pub fn llme_plan_mux_output_with_target(
    info: FfiMediaInfo,
    keep_indices: Vec<i32>,
    external_tracks: Vec<FfiTrackInfo>,
    target_container: Option<String>,
) -> FfiOutputPlan {
    let core_info: MediaInfo = info.into();
    let ext: Vec<TrackInfo> = external_tracks.into_iter().map(Into::into).collect();
    llme_core::plan_mux_output_with_target(
        &core_info,
        &keep_indices,
        &ext,
        target_container.as_deref(),
    )
    .into()
}

#[uniffi::export]
pub fn llme_evaluate_mux_compatibility(
    info: FfiMediaInfo,
    keep_indices: Vec<i32>,
    external_tracks: Vec<FfiTrackInfo>,
    target_container: Option<String>,
) -> FfiRemuxCompatibility {
    let core_info: MediaInfo = info.into();
    let ext: Vec<TrackInfo> = external_tracks.into_iter().map(Into::into).collect();
    llme_core::evaluate_mux_compatibility(
        &core_info,
        &keep_indices,
        &ext,
        target_container.as_deref(),
    )
    .into()
}

#[uniffi::export]
pub fn llme_guess_language_from_filename(filename: String) -> String {
    llme_core::guess_language_from_filename(&filename)
}

#[uniffi::export]
pub fn llme_find_keyframes_fd(
    input_fd: i32,
    filename_hint: String,
    video_stream_index: i32,
    target_us: i64,
) -> Result<FfiKeyframePair, FfiLlmeError> {
    llme_core::find_keyframes_fd(input_fd, &filename_hint, video_stream_index, target_us)
        .map(Into::into)
        .map_err(Into::into)
}

#[uniffi::export]
#[allow(clippy::too_many_arguments)]
pub fn llme_remux_range_fd(
    input_fd: i32,
    input_hint: String,
    output_fd: i32,
    output_format: Option<String>,
    output_hint: String,
    keep_indices: Vec<i32>,
    track_overrides: Vec<FfiTrackMetaOverride>,
    trim_start_us: i64,
    trim_end_us: i64,
    cancel: Option<Arc<LlmeCancelHandle>>,
    callback: Option<Box<dyn LlmeProgressCallback>>,
) -> Result<FfiRemuxStats, FfiLlmeError> {
    let core_overrides: Vec<TrackMetaOverride> =
        track_overrides.into_iter().map(Into::into).collect();
    let req = RemuxRequest {
        input_fd,
        input_hint: &input_hint,
        output_fd,
        output_format: output_format.as_deref(),
        output_hint: &output_hint,
        keep_indices: &keep_indices,
        track_overrides: &core_overrides,
    };
    let token_ref = cancel.as_deref().map(|c| &c.inner);

    llme_core::remux_range_fd(&req, trim_start_us, trim_end_us, token_ref, |upd| {
        if let Some(ref cb) = callback {
            cb.on_progress(upd.into());
        }
    })
    .map(Into::into)
    .map_err(Into::into)
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiMergeClipInput {
    pub input_fd: i32,
    pub input_hint: String,
    pub chapter_title: Option<String>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiMergeRequest {
    pub inputs: Vec<FfiMergeClipInput>,
    pub output_fd: i32,
    pub output_format: Option<String>,
    pub output_hint: String,
    pub create_chapters: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiMergeClipCheck {
    pub clip_index: i32,
    pub is_compatible: bool,
    pub reasons: Vec<String>,
}

impl From<MergeClipCheck> for FfiMergeClipCheck {
    fn from(c: MergeClipCheck) -> Self {
        Self {
            clip_index: c.clip_index,
            is_compatible: c.is_compatible,
            reasons: c.reasons,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiMergeCompatibility {
    pub is_ready: bool,
    pub effective_container: String,
    pub has_video: bool,
    pub total_duration_us: i64,
    pub total_size_bytes: i64,
    pub incompatible_count: i32,
    pub clip_checks: Vec<FfiMergeClipCheck>,
}

impl From<MergeCompatibility> for FfiMergeCompatibility {
    fn from(c: MergeCompatibility) -> Self {
        Self {
            is_ready: c.is_ready,
            effective_container: c.effective_container,
            has_video: c.has_video,
            total_duration_us: c.total_duration_us,
            total_size_bytes: c.total_size_bytes,
            incompatible_count: c.incompatible_count,
            clip_checks: c.clip_checks.into_iter().map(Into::into).collect(),
        }
    }
}

#[uniffi::export]
pub fn llme_evaluate_merge_compatibility(
    clips: Vec<FfiMediaInfo>,
    target_container: Option<String>,
) -> FfiMergeCompatibility {
    let core_clips: Vec<MediaInfo> = clips.into_iter().map(Into::into).collect();
    llme_core::evaluate_merge_compatibility(&core_clips, target_container.as_deref()).into()
}

#[uniffi::export]
pub fn llme_plan_merge_output(
    base: FfiMediaInfo,
    target_container: Option<String>,
) -> FfiOutputPlan {
    let core_base: MediaInfo = base.into();
    llme_core::plan_merge_output(&core_base, target_container.as_deref()).into()
}

#[uniffi::export]
pub fn llme_merge_fds(
    req: FfiMergeRequest,
    cancel: Option<Arc<LlmeCancelHandle>>,
    callback: Option<Box<dyn LlmeProgressCallback>>,
) -> Result<FfiRemuxStats, FfiLlmeError> {
    let core_inputs: Vec<MergeClipInput> = req
        .inputs
        .into_iter()
        .map(|c| MergeClipInput {
            input_fd: c.input_fd,
            input_hint: c.input_hint,
            chapter_title: c.chapter_title,
        })
        .collect();
    let core_req = MergeRequest {
        inputs: &core_inputs,
        output_fd: req.output_fd,
        output_format: req.output_format.as_deref(),
        output_hint: &req.output_hint,
        create_chapters: req.create_chapters,
    };
    let token_ref = cancel.as_deref().map(|c| &c.inner);

    llme_core::merge_fds(&core_req, token_ref, |upd| {
        if let Some(ref cb) = callback {
            cb.on_progress(upd.into());
        }
    })
    .map(Into::into)
    .map_err(Into::into)
}

#[uniffi::export]
pub fn llme_normalize_language_for_container(
    lang: String,
    container_hint: Option<String>,
) -> String {
    llme_core::normalize_language_for_container(&lang, container_hint.as_deref())
}

#[uniffi::export]
pub fn llme_sanitize_filename(raw: String) -> String {
    llme_core::sanitize_filename(&raw)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ffi_version_and_cancel_handle_work() {
        let ver = llme_engine_version();
        assert!(ver.contains("FFmpeg"));
        let handle = LlmeCancelHandle::new();
        assert!(!handle.is_cancelled());
        handle.cancel();
        assert!(handle.is_cancelled());
    }

    #[test]
    fn ffi_duplicate_bridge_preserves_rules() {
        let plan = llme_resolve_duplicate_name(
            vec!["clip_llme.mkv".to_string()],
            "clip_llme".to_string(),
            "mkv".to_string(),
            false,
            true,
        );
        assert_eq!(plan.target_filename, "clip_llme (2).mkv");
        assert!(plan.show_rename_checkbox);
        assert_eq!(plan.rename_existing_to, None);
    }
}
