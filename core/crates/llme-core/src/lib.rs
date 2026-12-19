pub mod engine;
pub mod error;
pub mod format;
pub mod model;
pub mod naming;
pub use naming::{container_requires_iso_639_2, normalize_language_for_container};

pub use engine::{merge_fds, MergeRequest};

pub use engine::{
    ffmpeg_version, find_keyframes_fd, inspect_fd, mux_fds, remux_fd, remux_range_fd, MuxRequest,
    RemuxRequest,
};
#[cfg(unix)]
pub use engine::{inspect_path, remux_path};
pub use error::LlmeError;
pub use format::{format_bitrate, format_bytes, format_duration, format_mediainfo_report};
pub use model::{
    CancelToken, ChapterInfo, ContainerCompatStatus, ContainerOption, DuplicatePlan,
    ExternalSourceMuxInput, ExternalTrackMuxSpec, KeyframePair, MediaInfo, MergeClipCheck,
    MergeClipInput, MergeCompatibility, OutputFolder, OutputPlan, ProgressUpdate,
    RemuxCompatibility, RemuxStats, TrackInfo, TrackKind, TrackMetaOverride,
};
pub use naming::{
    evaluate_merge_compatibility, evaluate_mux_compatibility, evaluate_remux_compatibility,
    guess_language_from_filename, is_track_compatible_with_container, plan_extract_output,
    plan_merge_output, plan_mux_output_with_target, plan_remux_output,
    plan_remux_output_with_target, resolve_duplicate_name, sanitize_filename,
};

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sanitize_preserves_unicode_and_strips_illegal_chars() {
        assert_eq!(
            sanitize_filename("लद्दाख:ट्रिप/2026*4K"),
            "लद्दाख_ट्रिप_2026_4K"
        );
        assert_eq!(sanitize_filename("   ...  "), "output");
    }

    #[test]
    fn duplicate_rules_follow_locked_1_2_3_behavior() {
        // 1st save -> plain name, no checkbox
        let p1 = resolve_duplicate_name(&[], "Movie_llme", "mkv", true, true);
        assert_eq!(p1.target_filename, "Movie_llme.mkv");
        assert!(!p1.show_rename_checkbox);
        assert_eq!(p1.rename_existing_to, None);

        // 2nd save (checked + allowed) -> existing becomes (1), new becomes (2)
        let existing_1 = vec!["Movie_llme.mkv".to_string()];
        let p2_on = resolve_duplicate_name(&existing_1, "Movie_llme", "mkv", true, true);
        assert_eq!(p2_on.target_filename, "Movie_llme (2).mkv");
        assert!(p2_on.show_rename_checkbox);
        assert_eq!(
            p2_on.rename_existing_to.as_deref(),
            Some("Movie_llme (1).mkv")
        );

        // 2nd save (user unchecked) -> existing untouched, new STILL starts at (2)
        let p2_off = resolve_duplicate_name(&existing_1, "Movie_llme", "mkv", false, true);
        assert_eq!(p2_off.target_filename, "Movie_llme (2).mkv");
        assert!(p2_off.show_rename_checkbox);
        assert_eq!(p2_off.rename_existing_to, None);

        // 2nd save (Android Scoped Storage denies rename) -> new STILL starts at (2)
        let p2_denied = resolve_duplicate_name(&existing_1, "Movie_llme", "mkv", true, false);
        assert_eq!(p2_denied.target_filename, "Movie_llme (2).mkv");
        assert_eq!(p2_denied.rename_existing_to, None);

        // 3rd save -> (3) directly, NO checkbox
        let existing_2 = vec![
            "Movie_llme (1).mkv".to_string(),
            "Movie_llme (2).mkv".to_string(),
        ];
        let p3 = resolve_duplicate_name(&existing_2, "Movie_llme", "mkv", true, true);
        assert_eq!(p3.target_filename, "Movie_llme (3).mkv");
        assert!(!p3.show_rename_checkbox);
        assert_eq!(p3.rename_existing_to, None);

        // 3rd save when user opted out on 2nd -> plain + (2) exist -> (3), NO checkbox
        let existing_2_optout = vec![
            "Movie_llme.mkv".to_string(),
            "Movie_llme (2).mkv".to_string(),
        ];
        let p3b = resolve_duplicate_name(&existing_2_optout, "Movie_llme", "mkv", true, true);
        assert_eq!(p3b.target_filename, "Movie_llme (3).mkv");
        assert!(p3b.show_rename_checkbox);
    }

    #[test]
    fn negative_fd_and_empty_tracks_rejected_cleanly() {
        assert!(matches!(
            inspect_fd(-1, "bad.mkv"),
            Err(LlmeError::InvalidArgument(_))
        ));
        let req = RemuxRequest {
            input_fd: 0,
            input_hint: "a.mkv",
            output_fd: 1,
            output_format: Some("matroska"),
            output_hint: "b.mkv",
            keep_indices: &[],
            track_overrides: &[],
        };
        assert!(matches!(
            remux_fd(&req, None, |_| {}),
            Err(LlmeError::InvalidArgument(_))
        ));
    }

    #[test]
    fn pre_cancelled_token_aborts_immediately() {
        let token = CancelToken::new();
        token.cancel();
        let req = RemuxRequest {
            input_fd: 0,
            input_hint: "a.mkv",
            output_fd: 1,
            output_format: Some("matroska"),
            output_hint: "b.mkv",
            keep_indices: &[0],
            track_overrides: &[],
        };
        assert_eq!(
            remux_fd(&req, Some(&token), |_| {}),
            Err(LlmeError::Cancelled)
        );
    }

    #[test]
    fn pcm_pgs_and_utf8_255_byte_limit() {
        let long_hindi = "लद्दाख_".repeat(45);
        let plan = resolve_duplicate_name(&[], &long_hindi, "mkv", true, true);
        assert!(plan.target_filename.len() <= 255);
        assert!(plan.target_filename.ends_with(".mkv"));

        let pcm_track = TrackInfo {
            stream_index: 1,
            kind: TrackKind::Audio,
            codec_name: "pcm_s16le".to_string(),
            codec_long_name: "PCM".to_string(),
            language: "eng".to_string(),
            title: String::new(),
            bitrate: 1_536_000,
            is_default: false,
            is_forced: false,
            is_attached_pic: false,
            width: 0,
            height: 0,
            sar_num: 1,
            sar_den: 1,
            fps: 0.0,
            bit_depth: 0,
            hdr_type: String::new(),
            rotation: 0,
            channels: 2,
            channel_layout: "stereo".to_string(),
            sample_rate: 48000,
            is_bitmap_subtitle: false,
        };
        let pgs_track = TrackInfo {
            stream_index: 2,
            kind: TrackKind::Subtitle,
            codec_name: "hdmv_pgs_subtitle".to_string(),
            codec_long_name: "PGS".to_string(),
            language: "hin".to_string(),
            title: String::new(),
            bitrate: 0,
            is_default: false,
            is_forced: false,
            is_attached_pic: false,
            width: 0,
            height: 0,
            sar_num: 1,
            sar_den: 1,
            fps: 0.0,
            bit_depth: 0,
            hdr_type: String::new(),
            rotation: 0,
            channels: 0,
            channel_layout: String::new(),
            sample_rate: 0,
            is_bitmap_subtitle: true,
        };
        let info = MediaInfo {
            file_name: format!("{long_hindi}.mkv"),
            format_name: "matroska".to_string(),
            format_long_name: "Matroska".to_string(),
            duration_us: 10_000_000,
            file_size: 10_000_000,
            overall_bitrate: 8_000_000,
            chapter_count: 0,
            attachment_count: 0,
            chapters: Vec::new(),
            tracks: vec![pcm_track.clone(), pgs_track.clone()],
        };
        let wav_plan = plan_extract_output(&info, &pcm_track);
        assert_eq!(wav_plan.extension, "wav");
        assert!(wav_plan.base_name.len() + 5 <= 255);
        let sup_plan = plan_extract_output(&info, &pgs_track);
        assert_eq!(sup_plan.extension, "sup");
    }

    #[test]
    fn duplicate_rules_fill_lowest_gap_starting_at_2() {
        // Plain + (3) + (4) -> should pick (2), never (5)
        let p1 = resolve_duplicate_name(
            &[
                "movie_llme.mkv".to_string(),
                "movie_llme (3).mkv".to_string(),
                "movie_llme (4).mkv".to_string(),
            ],
            "movie_llme",
            "mkv",
            true,
            true,
        );
        assert_eq!(p1.target_filename, "movie_llme (2).mkv");
        assert!(p1.show_rename_checkbox);
        assert_eq!(p1.rename_existing_to.as_deref(), Some("movie_llme (1).mkv"));

        // Plain + (2) (e.g. user removed (1) in file manager) -> target (3) AND offer rename plain -> (1)
        let p_re1 = resolve_duplicate_name(
            &[
                "movie_llme.mkv".to_string(),
                "movie_llme (2).mkv".to_string(),
            ],
            "movie_llme",
            "mkv",
            true,
            true,
        );
        assert_eq!(p_re1.target_filename, "movie_llme (3).mkv");
        assert!(p_re1.show_rename_checkbox);
        assert_eq!(
            p_re1.rename_existing_to.as_deref(),
            Some("movie_llme (1).mkv")
        );

        // Case #8: Plain + (1) -> Option B: offer rename plain -> (2), new -> (3)
        let p_case8 = resolve_duplicate_name(
            &[
                "movie_llme.mkv".to_string(),
                "movie_llme (1).mkv".to_string(),
            ],
            "movie_llme",
            "mkv",
            true,
            true,
        );
        assert_eq!(p_case8.target_filename, "movie_llme (3).mkv");
        assert!(p_case8.show_rename_checkbox);
        assert_eq!(
            p_case8.rename_existing_to.as_deref(),
            Some("movie_llme (2).mkv")
        );

        // Case #9: Plain + (1) + (2) -> Option B: offer rename plain -> (3), new -> (4)
        let p_has1 = resolve_duplicate_name(
            &[
                "movie_llme.mkv".to_string(),
                "movie_llme (1).mkv".to_string(),
                "movie_llme (2).mkv".to_string(),
            ],
            "movie_llme",
            "mkv",
            true,
            true,
        );
        assert_eq!(p_has1.target_filename, "movie_llme (4).mkv");
        assert!(p_has1.show_rename_checkbox);
        assert_eq!(
            p_has1.rename_existing_to.as_deref(),
            Some("movie_llme (3).mkv")
        );

        // Case #9 unchecked -> plain stays, new -> (3)
        let p_has1_off = resolve_duplicate_name(
            &[
                "movie_llme.mkv".to_string(),
                "movie_llme (1).mkv".to_string(),
                "movie_llme (2).mkv".to_string(),
            ],
            "movie_llme",
            "mkv",
            false,
            true,
        );
        assert_eq!(p_has1_off.target_filename, "movie_llme (3).mkv");
        assert!(p_has1_off.show_rename_checkbox);
        assert_eq!(p_has1_off.rename_existing_to, None);

        // Plain deleted + (2), (3), (4) exist -> fills missing (1)
        let p2 = resolve_duplicate_name(
            &[
                "movie_llme (2).mkv".to_string(),
                "movie_llme (3).mkv".to_string(),
                "movie_llme (4).mkv".to_string(),
            ],
            "movie_llme",
            "mkv",
            true,
            true,
        );
        assert_eq!(p2.target_filename, "movie_llme (1).mkv");

        // Plain deleted + only (3), (4) exist -> fills missing (1)
        let p2b = resolve_duplicate_name(
            &[
                "movie_llme (3).mkv".to_string(),
                "movie_llme (4).mkv".to_string(),
            ],
            "movie_llme",
            "mkv",
            true,
            true,
        );
        assert_eq!(p2b.target_filename, "movie_llme (1).mkv");

        // Once (2), (3), (4) exist -> picks (5)
        let p3 = resolve_duplicate_name(
            &[
                "movie_llme.mkv".to_string(),
                "movie_llme (2).mkv".to_string(),
                "movie_llme (3).mkv".to_string(),
                "movie_llme (4).mkv".to_string(),
            ],
            "movie_llme",
            "mkv",
            true,
            true,
        );
        assert_eq!(p3.target_filename, "movie_llme (5).mkv");

        // Middle gap: (1), (2), (4) -> picks (3)
        let p4 = resolve_duplicate_name(
            &[
                "movie_llme (1).mkv".to_string(),
                "movie_llme (2).mkv".to_string(),
                "movie_llme (4).mkv".to_string(),
            ],
            "movie_llme",
            "mkv",
            true,
            true,
        );
        assert_eq!(p4.target_filename, "movie_llme (3).mkv");
    }

    #[test]
    fn exhaustive_512_duplicate_naming_matrix() {
        // Test all 2^7 = 128 subsets of {plain, (1), (2), (3), (4), (5), (6)}
        // across all 4 combinations of (rename_checked, can_rename) = 512 scenarios.
        for mask in 0u32..128 {
            let has_plain = (mask & 1) != 0;
            let mut existing = Vec::new();
            if has_plain {
                existing.push("clip.mkv".to_string());
            }
            for n in 1u32..=6 {
                if (mask & (1 << n)) != 0 {
                    existing.push(format!("clip ({n}).mkv"));
                }
            }
            let existing_lower: std::collections::HashSet<String> =
                existing.iter().map(|s| s.to_lowercase()).collect();

            for &can_rename in &[false, true] {
                for &checked in &[false, true] {
                    let plan =
                        resolve_duplicate_name(&existing, "clip", "mkv", checked, can_rename);
                    let target_l = plan.target_filename.to_lowercase();

                    assert!(
                        !existing_lower.contains(&target_l),
                        "Collision on mask={mask} can={can_rename} chk={checked}: {plan:?}"
                    );
                    assert!(plan.target_filename.len() <= 255);

                    if !has_plain {
                        assert!(!plan.show_rename_checkbox);
                        assert_eq!(plan.rename_existing_to, None);
                        if mask == 0 {
                            assert_eq!(plan.target_filename, "clip.mkv");
                        }
                    } else {
                        assert_eq!(plan.show_rename_checkbox, can_rename);
                        assert_ne!(plan.target_filename, "clip.mkv");
                        assert_ne!(plan.target_filename, "clip (1).mkv");
                        if can_rename && checked {
                            let ren = plan
                                .rename_existing_to
                                .as_ref()
                                .expect("expected rename target");
                            let ren_l = ren.to_lowercase();
                            assert!(!existing_lower.contains(&ren_l));
                            assert_ne!(ren_l, target_l);
                        } else {
                            assert_eq!(plan.rename_existing_to, None);
                        }
                    }
                }
            }
        }
    }

    #[test]
    fn hide_folder_path_toggle_redacts_complete_path() {
        let info = MediaInfo {
            file_name: "demo.mkv".to_string(),
            format_name: "matroska".to_string(),
            format_long_name: "Matroska".to_string(),
            duration_us: 65_000_000,
            file_size: 10_485_760,
            overall_bitrate: 1_280_000,
            chapter_count: 0,
            attachment_count: 0,
            chapters: Vec::new(),
            tracks: vec![],
        };
        let shown = format_mediainfo_report(&info, Some("/sdcard/Private/demo.mkv"), false);
        assert!(shown.contains("/sdcard/Private/demo.mkv"));
        let hidden = format_mediainfo_report(&info, Some("/sdcard/Private/demo.mkv"), true);
        assert!(!hidden.contains("/sdcard/Private/demo.mkv"));
        assert!(hidden.contains("demo.mkv"));
    }

    #[test]
    fn remux_compatibility_matrix_detects_incompatible_streams() {
        let mk_track = |idx: i32, kind: TrackKind, codec: &str| TrackInfo {
            stream_index: idx,
            kind,
            codec_name: codec.to_string(),
            codec_long_name: codec.to_string(),
            language: "eng".to_string(),
            title: String::new(),
            bitrate: 1000,
            is_default: idx == 0,
            is_forced: false,
            is_attached_pic: false,
            width: if kind == TrackKind::Video { 1920 } else { 0 },
            height: if kind == TrackKind::Video { 1080 } else { 0 },
            sar_num: 1,
            sar_den: 1,
            fps: if kind == TrackKind::Video { 24.0 } else { 0.0 },
            bit_depth: if kind == TrackKind::Video { 8 } else { 0 },
            hdr_type: String::new(),
            rotation: 0,
            channels: if kind == TrackKind::Audio { 2 } else { 0 },
            channel_layout: String::new(),
            sample_rate: if kind == TrackKind::Audio { 48000 } else { 0 },
            is_bitmap_subtitle: false,
        };

        let info = MediaInfo {
            file_name: "movie.mkv".to_string(),
            format_name: "matroska,webm".to_string(),
            format_long_name: "Matroska".to_string(),
            duration_us: 10_000_000,
            file_size: 1024 * 1024,
            overall_bitrate: 800_000,
            chapter_count: 0,
            attachment_count: 0,
            chapters: Vec::new(),
            tracks: vec![
                mk_track(0, TrackKind::Video, "hevc"),
                mk_track(1, TrackKind::Audio, "aac"),
                mk_track(2, TrackKind::Audio, "truehd"),
                mk_track(3, TrackKind::Subtitle, "subrip"),
            ],
        };

        // All tracks -> MP4 should flag TrueHD (#2) and SubRip (#3) as Partial
        let mp4_all = evaluate_remux_compatibility(&info, &[0, 1, 2, 3], Some("mp4"));
        assert_eq!(mp4_all.effective_container, "mp4");
        assert_eq!(mp4_all.effective_muxer_format, "mp4");
        assert!(!mp4_all.is_same_as_source);
        assert_eq!(mp4_all.status, ContainerCompatStatus::Partial);
        assert_eq!(mp4_all.incompatible_indices, vec![2, 3]);

        // Excluding #2 and #3 -> MP4 becomes fully Compatible
        let mp4_clean = evaluate_remux_compatibility(&info, &[0, 1], Some("mp4"));
        assert_eq!(mp4_clean.status, ContainerCompatStatus::Compatible);
        assert!(mp4_clean.incompatible_indices.is_empty());

        // WebM blocks HEVC video completely
        let webm_eval = evaluate_remux_compatibility(&info, &[0, 1], Some("webm"));
        assert_eq!(webm_eval.status, ContainerCompatStatus::Blocked);
    }

    #[test]
    fn language_guess_and_mux_compat_handle_external_tracks() {
        assert_eq!(guess_language_from_filename("Movie_25fps.hin.srt"), "hin");
        assert_eq!(
            guess_language_from_filename("Styled_Captions.eng.ass"),
            "eng"
        );
        assert_eq!(guess_language_from_filename("Director_Hindi.m4a"), "hin");
        assert_eq!(guess_language_from_filename("plain_track.opus"), "und");

        let mk_track = |idx: i32, kind: TrackKind, codec: &str| TrackInfo {
            stream_index: idx,
            kind,
            codec_name: codec.to_string(),
            codec_long_name: codec.to_string(),
            language: "eng".to_string(),
            title: String::new(),
            bitrate: 1000,
            is_default: false,
            is_forced: false,
            is_attached_pic: false,
            width: if kind == TrackKind::Video { 1920 } else { 0 },
            height: if kind == TrackKind::Video { 1080 } else { 0 },
            sar_num: 1,
            sar_den: 1,
            fps: if kind == TrackKind::Video { 24.0 } else { 0.0 },
            bit_depth: if kind == TrackKind::Video { 8 } else { 0 },
            hdr_type: String::new(),
            rotation: 0,
            channels: if kind == TrackKind::Audio { 2 } else { 0 },
            channel_layout: String::new(),
            sample_rate: if kind == TrackKind::Audio { 48000 } else { 0 },
            is_bitmap_subtitle: false,
        };

        let mp4_info = MediaInfo {
            file_name: "clip.mp4".to_string(),
            format_name: "mp4".to_string(),
            format_long_name: "MP4".to_string(),
            duration_us: 10_000_000,
            file_size: 1024 * 1024,
            overall_bitrate: 800_000,
            chapter_count: 0,
            attachment_count: 0,
            chapters: Vec::new(),
            tracks: vec![
                mk_track(0, TrackKind::Video, "h264"),
                mk_track(1, TrackKind::Audio, "aac"),
            ],
        };

        let ext_ass = vec![mk_track(0, TrackKind::Subtitle, "ass")];
        // Adding ASS to MP4 without changing container -> flags external track #0 as incompatible
        let c_mp4 = evaluate_mux_compatibility(&mp4_info, &[0, 1], &ext_ass, Some("mp4"));
        assert_eq!(c_mp4.status, ContainerCompatStatus::Partial);
        assert!(c_mp4.incompatible_indices.is_empty());
        assert_eq!(c_mp4.incompatible_external_positions, vec![0]);

        // Switching target to MKV -> completely compatible
        let c_mkv = evaluate_mux_compatibility(&mp4_info, &[0, 1], &ext_ass, Some("mkv"));
        assert_eq!(c_mkv.status, ContainerCompatStatus::Compatible);
        assert!(c_mkv.incompatible_external_positions.is_empty());
    }
}
