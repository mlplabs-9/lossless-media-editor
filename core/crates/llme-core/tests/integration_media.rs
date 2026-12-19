use llme_core::{
    format_mediainfo_report, inspect_path, plan_extract_output, plan_remux_output, remux_path,
    CancelToken, LlmeError, TrackKind,
};
use std::fs;
use std::path::{Path, PathBuf};
use std::process::Command;

fn temp_test_dir(tag: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!("llme_it_{}_{}", std::process::id(), tag));
    let _ = fs::remove_dir_all(&dir);
    fs::create_dir_all(&dir).expect("create temp dir");
    dir
}

fn generate_multitrack_mkv(dir: &Path, filename: &str) -> PathBuf {
    let srt_path = dir.join("sample.srt");
    fs::write(
        &srt_path,
        "1\n00:00:00,500 --> 00:00:02,500\nHello LLME\n\n2\n00:00:03,000 --> 00:00:05,000\nनमस्ते लद्दाख\n",
    )
    .expect("write sample srt");

    let out_mkv = dir.join(filename);
    let status = Command::new("ffmpeg")
        .args([
            "-nostdin",
            "-y",
            "-hide_banner",
            "-loglevel",
            "error",
            "-f",
            "lavfi",
            "-i",
            "testsrc=duration=6:size=640x360:rate=30",
            "-f",
            "lavfi",
            "-i",
            "sine=frequency=440:duration=6:sample_rate=48000",
            "-f",
            "lavfi",
            "-i",
            "sine=frequency=880:duration=6:sample_rate=48000",
            "-i",
            srt_path.to_str().unwrap(),
            "-map",
            "0:v",
            "-map",
            "1:a",
            "-map",
            "2:a",
            "-map",
            "3:s",
            "-c:v",
            "mpeg4",
            "-b:v",
            "800k",
            "-c:a:0",
            "aac",
            "-b:a:0",
            "128k",
            "-c:a:1",
            "flac",
            "-c:s",
            "subrip",
            "-metadata:s:a:0",
            "language=hin",
            "-metadata:s:a:0",
            "title=Hindi Stereo",
            "-metadata:s:a:1",
            "language=eng",
            "-metadata:s:a:1",
            "title=English FLAC",
            "-metadata:s:s:0",
            "language=eng",
            "-metadata:s:s:0",
            "title=English Sub",
            out_mkv.to_str().unwrap(),
        ])
        .status()
        .expect("run ffmpeg to generate fixture");
    assert!(status.success(), "ffmpeg fixture generation failed");
    out_mkv
}

#[test]
fn end_to_end_probe_remux_and_extract_on_unicode_file() {
    let dir = temp_test_dir("e2e");
    let input = generate_multitrack_mkv(&dir, "लद्दाख_टेस्ट_2026.mkv");

    // 1. Inspect (MediaInfo)
    let info = inspect_path(&input).expect("probe sample mkv");
    assert_eq!(info.video_count(), 1);
    assert_eq!(info.audio_count(), 2);
    assert_eq!(info.subtitle_count(), 1);
    assert!(info.duration_us >= 5_500_000);

    let video = info
        .tracks
        .iter()
        .find(|t| t.kind == TrackKind::Video)
        .unwrap();
    assert_eq!((video.width, video.height), (640, 360));

    let audios: Vec<_> = info
        .tracks
        .iter()
        .filter(|t| t.kind == TrackKind::Audio)
        .collect();
    assert_eq!(audios[0].language, "hin");
    assert_eq!(audios[0].title, "Hindi Stereo");
    assert_eq!(audios[1].language, "eng");

    let sub = info
        .tracks
        .iter()
        .find(|t| t.kind == TrackKind::Subtitle)
        .unwrap();
    assert!(!sub.is_bitmap_subtitle);

    let report = format_mediainfo_report(&info, Some(input.to_str().unwrap()), true);
    assert!(report.contains("लद्दाख_टेस्ट_2026.mkv"));
    assert!(!report.contains(dir.to_str().unwrap()));

    // 2. Remux (Keep Video + Hindi Audio only; remove English FLAC + Subtitle)
    let keep = vec![video.stream_index, audios[0].stream_index];
    let remux_plan = plan_remux_output(&info, &keep);
    assert_eq!(remux_plan.extension, "mkv");
    let remux_out = dir.join(format!("{}.{}", remux_plan.base_name, remux_plan.extension));
    let stats = remux_path(
        &input,
        &remux_out,
        Some(&remux_plan.muxer_format),
        &keep,
        None,
        |_| {},
    )
    .expect("remux video + 1 audio");
    assert!(stats.bytes_written > 0 && stats.packets_copied > 100);

    let remux_info = inspect_path(&remux_out).expect("probe remuxed output");
    assert_eq!(remux_info.video_count(), 1);
    assert_eq!(remux_info.audio_count(), 1);
    assert_eq!(remux_info.subtitle_count(), 0);
    assert_eq!(remux_info.tracks[1].language, "hin");

    // 3. Single-tap Extract Audio (AAC -> .m4a)
    let a_plan = plan_extract_output(&info, audios[0]);
    assert_eq!(a_plan.extension, "m4a");
    let a_out = dir.join(format!("{}.{}", a_plan.base_name, a_plan.extension));
    remux_path(
        &input,
        &a_out,
        Some(&a_plan.muxer_format),
        &[audios[0].stream_index],
        None,
        |_| {},
    )
    .expect("extract AAC to m4a");
    let a_info = inspect_path(&a_out).expect("probe extracted m4a");
    assert_eq!(a_info.video_count(), 0);
    assert_eq!(a_info.audio_count(), 1);

    // 4. Single-tap Extract Subtitle (SubRip -> .srt)
    let s_plan = plan_extract_output(&info, sub);
    assert_eq!(s_plan.extension, "srt");
    let s_out = dir.join(format!("{}.{}", s_plan.base_name, s_plan.extension));
    remux_path(
        &input,
        &s_out,
        Some(&s_plan.muxer_format),
        &[sub.stream_index],
        None,
        |_| {},
    )
    .expect("extract subtitle to srt");
    let srt_text = fs::read_to_string(&s_out).expect("read extracted srt");
    assert!(srt_text.contains("Hello LLME") && srt_text.contains("नमस्ते लद्दाख"));

    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn negative_edge_cases_corrupt_empty_and_midflight_cancel() {
    let dir = temp_test_dir("neg");

    // 1. Empty 0-byte file
    let empty_file = dir.join("empty.mkv");
    fs::write(&empty_file, b"").unwrap();
    assert!(matches!(
        inspect_path(&empty_file),
        Err(LlmeError::InvalidMedia(_))
    ));

    // 2. Corrupt garbage bytes
    let corrupt_file = dir.join("corrupt.mp4");
    fs::write(
        &corrupt_file,
        vec![0xDE, 0xAD, 0xBE, 0xEF, 0x42, 0x99, 0x00, 0x11],
    )
    .unwrap();
    assert!(matches!(
        inspect_path(&corrupt_file),
        Err(LlmeError::InvalidMedia(_))
    ));

    // 3. Mid-flight Cancel triggers clean abort & deletes incomplete output file
    let valid = generate_multitrack_mkv(&dir, "cancel_src.mkv");
    let cancel_out = dir.join("should_be_deleted.mkv");
    let token = CancelToken::new();
    let token_in_cb = token.clone();

    let res = remux_path(
        &valid,
        &cancel_out,
        Some("matroska"),
        &[0, 1, 2],
        Some(&token),
        |p| {
            if p.packets_copied >= 128 {
                token_in_cb.cancel();
            }
        },
    );
    assert_eq!(res, Err(LlmeError::Cancelled));
    assert!(
        !cancel_out.exists(),
        "incomplete file must be deleted on cancel"
    );

    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn bframe_mkv_remux_and_clean_format_name() {
    let dir = temp_test_dir("bframe");
    let src = dir.join("movie_bframes.mkv");
    let status = Command::new("ffmpeg")
        .args([
            "-nostdin",
            "-y",
            "-hide_banner",
            "-loglevel",
            "error",
            "-f",
            "lavfi",
            "-i",
            "testsrc2=duration=4:size=640x360:rate=24",
            "-f",
            "lavfi",
            "-i",
            "sine=frequency=440:duration=4:sample_rate=48000",
            "-map",
            "0:v",
            "-map",
            "1:a",
            "-c:v",
            "mpeg4",
            "-bf",
            "3",
            "-b:v",
            "900k",
            "-c:a",
            "aac",
            "-b:a",
            "128k",
            src.to_str().unwrap(),
        ])
        .status()
        .expect("generate b-frame mkv");
    assert!(status.success(), "ffmpeg b-frame fixture failed");

    let info = inspect_path(&src).expect("probe b-frame mkv");
    assert_eq!(info.format_name, "MKV");
    assert_eq!(info.format_long_name, "Matroska Video");

    let out_full = dir.join("movie_bframes_llme.mkv");
    let stats = remux_path(&src, &out_full, Some("matroska"), &[0, 1], None, |_| {})
        .expect("remux b-frame video + audio");
    assert!(stats.bytes_written > 0 && stats.packets_copied > 90);

    let out_vonly = dir.join("movie_bframes_vonly.mkv");
    let vstats = remux_path(&src, &out_vonly, Some("matroska"), &[0], None, |_| {})
        .expect("remux b-frame video only");
    assert!(vstats.bytes_written > 0 && vstats.packets_copied > 80);

    let probed = inspect_path(&out_vonly).expect("probe output video only");
    assert_eq!(probed.video_count(), 1);
    assert_eq!(probed.audio_count(), 0);
    assert_eq!(probed.format_name, "MKV");

    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn cross_container_remux_mkv_mp4_webm_succeeds() {
    use llme_core::{
        evaluate_remux_compatibility, inspect_path, plan_remux_output_with_target, remux_path,
        ContainerCompatStatus,
    };
    use std::fs;
    use std::process::Command;
    use std::time::{SystemTime, UNIX_EPOCH};

    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_nanos();
    let tmp = std::env::temp_dir().join(format!("llme_remux_{}_{}", std::process::id(), nanos));
    let _ = fs::remove_dir_all(&tmp);
    fs::create_dir_all(&tmp).expect("create tmp dir");

    let srt_path = tmp.join("sub.srt");
    fs::write(&srt_path, "1\n00:00:01,000 --> 00:00:03,000\nHello LLME\n").expect("write srt");

    let src_mkv = tmp.join("source.mkv");
    let status = Command::new("ffmpeg")
        .args([
            "-nostdin",
            "-y",
            "-hide_banner",
            "-loglevel",
            "error",
            "-f",
            "lavfi",
            "-i",
            "testsrc=duration=3:size=320x240:rate=24",
            "-f",
            "lavfi",
            "-i",
            "sine=frequency=440:duration=3:sample_rate=48000",
            "-i",
            srt_path.to_str().unwrap(),
            "-map",
            "0:v",
            "-map",
            "1:a",
            "-map",
            "2:s",
            "-c:v",
            "mpeg4",
            "-b:v",
            "400k",
            "-c:a",
            "aac",
            "-c:s",
            "subrip",
            src_mkv.to_str().unwrap(),
        ])
        .status();

    let Ok(st) = status else {
        let _ = fs::remove_dir_all(&tmp);
        return;
    };
    if !st.success() {
        let _ = fs::remove_dir_all(&tmp);
        return;
    }

    let info = inspect_path(&src_mkv).expect("inspect source.mkv");
    assert_eq!(info.video_count(), 1);
    assert_eq!(info.audio_count(), 1);
    assert_eq!(info.subtitle_count(), 1);

    // MKV (MPEG4 + AAC + SubRip) -> MP4 should flag SubRip (#2) as incompatible
    let compat_all = evaluate_remux_compatibility(&info, &[0, 1, 2], Some("mp4"));
    assert_eq!(compat_all.status, ContainerCompatStatus::Partial);
    assert_eq!(compat_all.incompatible_indices, vec![2]);

    // Keep only compatible streams [0, 1] and remux MKV -> MP4
    let plan_mp4 = plan_remux_output_with_target(&info, &[0, 1], Some("mp4"));
    assert_eq!(plan_mp4.extension, "mp4");
    assert_eq!(plan_mp4.muxer_format, "mp4");

    let out_mp4 = tmp.join("remuxed.mp4");
    let stats = remux_path(
        &src_mkv,
        &out_mp4,
        Some(&plan_mp4.muxer_format),
        &[0, 1],
        None,
        |_| {},
    )
    .expect("remux MKV -> MP4");
    assert!(stats.packets_copied > 0);

    let mp4_info = inspect_path(&out_mp4).expect("inspect remuxed.mp4");
    assert_eq!(mp4_info.video_count(), 1);
    assert_eq!(mp4_info.audio_count(), 1);
    assert_eq!(mp4_info.subtitle_count(), 0);

    // Remux MP4 -> MKV round-trip
    let plan_mkv = plan_remux_output_with_target(&mp4_info, &[0, 1], Some("mkv"));
    assert_eq!(plan_mkv.extension, "mkv");
    let out_mkv = tmp.join("roundtrip.mkv");
    remux_path(
        &out_mp4,
        &out_mkv,
        Some(&plan_mkv.muxer_format),
        &[0, 1],
        None,
        |_| {},
    )
    .expect("remux MP4 -> MKV");
    let rt_info = inspect_path(&out_mkv).expect("inspect roundtrip.mkv");
    assert_eq!(rt_info.video_count(), 1);
    assert_eq!(rt_info.audio_count(), 1);

    let _ = fs::remove_dir_all(&tmp);
}

#[test]
fn external_muxin_audio_sub_delay_fps_clamp_and_video_import() {
    use llme_core::{
        inspect_path, mux_fds, ExternalSourceMuxInput, ExternalTrackMuxSpec, MuxRequest, TrackKind,
    };
    use std::fs::{self, File};
    use std::os::fd::AsRawFd;
    use std::process::Command;
    use std::time::{SystemTime, UNIX_EPOCH};

    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_nanos();
    let tmp = std::env::temp_dir().join(format!("llme_muxin_{}_{}", std::process::id(), nanos));
    let _ = fs::remove_dir_all(&tmp);
    fs::create_dir_all(&tmp).expect("create tmp dir");

    // 1. Primary 4s MP4 (H.264/MPEG4 + English AAC)
    let primary_mp4 = tmp.join("primary.mp4");
    let st1 = Command::new("ffmpeg")
        .args([
            "-nostdin",
            "-y",
            "-hide_banner",
            "-loglevel",
            "error",
            "-f",
            "lavfi",
            "-i",
            "testsrc=duration=4:size=320x240:rate=24",
            "-f",
            "lavfi",
            "-i",
            "sine=frequency=440:duration=4:sample_rate=48000",
            "-c:v",
            "mpeg4",
            "-b:v",
            "400k",
            "-c:a",
            "aac",
            primary_mp4.to_str().unwrap(),
        ])
        .status();
    let Ok(s1) = st1 else {
        let _ = fs::remove_dir_all(&tmp);
        return;
    };
    if !s1.success() {
        let _ = fs::remove_dir_all(&tmp);
        return;
    }

    // 2. Second MKV (8s, longer than primary) to test direct audio track import + clamp_duration_us + negative delay
    let second_mkv = tmp.join("dubbed_source.mkv");
    let st2 = Command::new("ffmpeg")
        .args([
            "-nostdin",
            "-y",
            "-hide_banner",
            "-loglevel",
            "error",
            "-f",
            "lavfi",
            "-i",
            "testsrc=duration=8:size=160x120:rate=24",
            "-f",
            "lavfi",
            "-i",
            "sine=frequency=880:duration=8:sample_rate=48000",
            "-c:v",
            "mpeg4",
            "-b:v",
            "200k",
            "-c:a",
            "aac",
            second_mkv.to_str().unwrap(),
        ])
        .status();
    let Ok(s2) = st2 else {
        let _ = fs::remove_dir_all(&tmp);
        return;
    };
    if !s2.success() {
        let _ = fs::remove_dir_all(&tmp);
        return;
    }

    // 3. Standalone UTF-8 Hindi SRT with 2 cues (test FPS rescale 25/24 + +250ms delay)
    let ext_srt = tmp.join("movie_25fps.hin.srt");
    fs::write(
        &ext_srt,
        "1\n00:00:00,500 --> 00:00:01,500\nनमस्ते LLME\n\n2\n00:00:02,000 --> 00:00:03,200\nदूसरा सबटाइटल\n",
    )
    .expect("write ext srt");

    let primary_info = inspect_path(&primary_mp4).expect("inspect primary");
    let f_primary = File::open(&primary_mp4).expect("open primary");
    let f_second = File::open(&second_mkv).expect("open second");
    let f_srt = File::open(&ext_srt).expect("open srt");

    let out_mkv = tmp.join("muxed_out.mkv");
    let f_out = File::create(&out_mkv).expect("create output");

    let ext_inputs = vec![
        ExternalSourceMuxInput {
            input_fd: f_second.as_raw_fd(),
            input_hint: "dubbed_source.mkv".to_string(),
            tracks: vec![ExternalTrackMuxSpec {
                stream_index: 1, // audio only from 2nd video
                delay_ms: -500,  // negative delay -> skip pre-0 packets safely
                ts_scale: 1.0,
                clamp_duration_us: primary_info.duration_us, // clamp 8s audio to 4s video
                title: Some("Hindi Dub Imported".to_string()),
                language: Some("hin".to_string()),
                set_default: Some(true),
                set_forced: Some(false),
            }],
        },
        ExternalSourceMuxInput {
            input_fd: f_srt.as_raw_fd(),
            input_hint: "movie_25fps.hin.srt".to_string(),
            tracks: vec![ExternalTrackMuxSpec {
                stream_index: 0,
                delay_ms: 250,
                ts_scale: 25.0 / 24.0,
                clamp_duration_us: 0,
                title: Some("Hindi Rescaled Sub".to_string()),
                language: Some("hin".to_string()),
                set_default: Some(false),
                set_forced: Some(true),
            }],
        },
    ];

    let req = MuxRequest {
        primary_fd: f_primary.as_raw_fd(),
        primary_hint: "primary.mp4",
        keep_indices: &[0, 1],
        external_inputs: &ext_inputs,
        output_fd: f_out.as_raw_fd(),
        output_format: Some("matroska"),
        output_hint: "muxed_out.mkv",
        primary_overrides: &[],
    };

    let mut last_pct = -1.0f64;
    let stats = mux_fds(&req, None, |upd| {
        assert!(
            upd.progress_pct + 1e-9 >= last_pct,
            "progress moved backward: {} -> {}",
            last_pct,
            upd.progress_pct
        );
        last_pct = upd.progress_pct;
    })
    .expect("mux_fds succeeds");
    assert!(
        (last_pct - 100.0).abs() < 1e-6,
        "final progress was {}",
        last_pct
    );
    assert!(stats.packets_copied > 0);
    drop(f_out);

    let out_info = inspect_path(&out_mkv).expect("inspect muxed_out.mkv");
    assert_eq!(out_info.video_count(), 1);
    assert_eq!(out_info.audio_count(), 2);
    assert_eq!(out_info.subtitle_count(), 1);

    let imported_audio = out_info
        .tracks
        .iter()
        .find(|t| t.kind == TrackKind::Audio && t.title == "Hindi Dub Imported")
        .expect("imported audio metadata preserved");
    assert_eq!(imported_audio.language, "hin");
    assert!(imported_audio.is_default);

    let added_sub = out_info
        .tracks
        .iter()
        .find(|t| t.kind == TrackKind::Subtitle)
        .expect("external subtitle present");
    assert_eq!(added_sub.title, "Hindi Rescaled Sub");
    assert_eq!(added_sub.language, "hin");
    assert!(added_sub.is_forced);

    // Output duration should remain clamped near 4s (not stretched to 8s)
    assert!(
        out_info.duration_us < 5_500_000,
        "duration was {}",
        out_info.duration_us
    );

    let _ = fs::remove_dir_all(&tmp);
}

#[test]
fn lossless_trim_keyframes_chapters_and_audio_exact() {
    use llme_core::{find_keyframes_fd, remux_range_fd, RemuxRequest};
    use std::os::fd::AsRawFd;

    let dir = temp_test_dir("trim_kf");
    let meta_path = dir.join("chapters.txt");
    fs::write(
        &meta_path,
        ";FFMETADATA1\n\
[CHAPTER]\nTIMEBASE=1/1000\nSTART=0\nEND=3000\ntitle=Intro Scene\n\
[CHAPTER]\nTIMEBASE=1/1000\nSTART=3000\nEND=6000\ntitle=Main Action\n",
    )
    .unwrap();

    // Generate 6-second MKV with deterministic 2-second keyframes (gop=60 @ 30fps) + 2 chapters
    let src_mkv = dir.join("trim_src.mkv");
    let status = Command::new("ffmpeg")
        .args([
            "-nostdin",
            "-y",
            "-hide_banner",
            "-loglevel",
            "error",
            "-f",
            "lavfi",
            "-i",
            "testsrc2=size=320x240:rate=30:duration=6",
            "-f",
            "lavfi",
            "-i",
            "sine=frequency=440:sample_rate=48000:duration=6",
            "-i",
            meta_path.to_str().unwrap(),
            "-map",
            "0:v",
            "-map",
            "1:a",
            "-map_metadata",
            "2",
            "-c:v",
            "libx264",
            "-g",
            "60",
            "-keyint_min",
            "60",
            "-sc_threshold",
            "0",
            "-c:a",
            "aac",
            src_mkv.to_str().unwrap(),
        ])
        .status()
        .expect("ffmpeg must be installed");
    assert!(status.success(), "failed to generate trim_src.mkv");

    // 1. Verify chapters are probed cleanly
    let probed = inspect_path(&src_mkv).expect("probe trim_src.mkv");
    assert_eq!(probed.chapters.len(), 2);
    assert_eq!(probed.chapters[0].title, "Intro Scene");
    assert_eq!(probed.chapters[1].title, "Main Action");
    assert!((probed.chapters[1].start_us - 3_000_000).abs() <= 200_000);

    // 2. Verify Prev & Next Keyframe lookup around 2.5s (keyframes at 0s, 2s, 4s)
    {
        let f = fs::File::open(&src_mkv).unwrap();
        let kf = find_keyframes_fd(f.as_raw_fd(), "trim_src.mkv", -1, 2_500_000)
            .expect("find_keyframes_fd succeeds");
        assert!(kf.has_video);
        assert!(!kf.is_exact, "2.5s should lie between 2s and 4s keyframes");
        assert!(
            (kf.prev_keyframe_us - 2_000_000).abs() <= 250_000,
            "prev_kf={}",
            kf.prev_keyframe_us
        );
        assert!(
            (kf.next_keyframe_us - 4_000_000).abs() <= 250_000,
            "next_kf={}",
            kf.next_keyframe_us
        );
    }

    // 3. Trim from Prev KF (2s) to 4.5s and verify monotonic progress + trimmed duration
    let trimmed_mkv = dir.join("trimmed.mkv");
    {
        let in_f = fs::File::open(&src_mkv).unwrap();
        let out_f = fs::File::create(&trimmed_mkv).unwrap();
        let req = RemuxRequest {
            input_fd: in_f.as_raw_fd(),
            input_hint: "trim_src.mkv",
            output_fd: out_f.as_raw_fd(),
            output_format: Some("matroska"),
            output_hint: "trimmed.mkv",
            keep_indices: &[0, 1],
            track_overrides: &[],
        };
        let mut last_pct = -1.0f64;
        let stats = remux_range_fd(&req, 2_000_000, 4_500_000, None, |u| {
            assert!(u.progress_pct + 1e-9 >= last_pct);
            last_pct = u.progress_pct;
        })
        .expect("remux_range_fd video trim succeeds");
        assert!(stats.packets_copied > 10);
        assert!((last_pct - 100.0).abs() < 1e-6);
    }

    let trimmed_info = inspect_path(&trimmed_mkv).expect("probe trimmed.mkv");
    assert_eq!(trimmed_info.video_count(), 1);
    assert_eq!(trimmed_info.audio_count(), 1);
    assert!(
        trimmed_info.duration_us >= 1_800_000 && trimmed_info.duration_us <= 3_200_000,
        "expected ~2.5s trimmed clip, got {} us",
        trimmed_info.duration_us
    );

    // 3b. Verify Next KF trim (starting at 4s on 6s clip -> ~2s output, never earlier 2s KF)
    let trimmed_next = dir.join("trimmed_next_kf.mkv");
    {
        let in_f = fs::File::open(&src_mkv).unwrap();
        let out_f = fs::File::create(&trimmed_next).unwrap();
        let req = RemuxRequest {
            input_fd: in_f.as_raw_fd(),
            input_hint: "trim_src.mkv",
            output_fd: out_f.as_raw_fd(),
            output_format: Some("matroska"),
            output_hint: "trimmed_next_kf.mkv",
            keep_indices: &[0, 1],
            track_overrides: &[],
        };
        remux_range_fd(&req, 4_000_000, 0, None, |_| {}).expect("Next KF trim succeeds");
    }
    let next_info = inspect_path(&trimmed_next).expect("probe trimmed_next_kf.mkv");
    assert!(
        next_info.duration_us >= 1_500_000 && next_info.duration_us <= 2_600_000,
        "expected ~2s Next-KF trimmed clip, got {} us",
        next_info.duration_us
    );

    // 4. Audio-only exact 1s trim (1s -> 4s on 6s M4A)
    let src_m4a = dir.join("audio_only.m4a");
    let st_a = Command::new("ffmpeg")
        .args([
            "-nostdin",
            "-y",
            "-hide_banner",
            "-loglevel",
            "error",
            "-f",
            "lavfi",
            "-i",
            "sine=frequency=520:sample_rate=48000:duration=6",
            "-c:a",
            "aac",
            src_m4a.to_str().unwrap(),
        ])
        .status()
        .unwrap();
    assert!(st_a.success());

    {
        let af = fs::File::open(&src_m4a).unwrap();
        let kf_a = find_keyframes_fd(af.as_raw_fd(), "audio_only.m4a", -1, 2_500_000).unwrap();
        assert!(!kf_a.has_video);
        assert!(kf_a.is_exact);
    }

    let trimmed_m4a = dir.join("audio_trimmed.m4a");
    {
        let in_f = fs::File::open(&src_m4a).unwrap();
        let out_f = fs::File::create(&trimmed_m4a).unwrap();
        let req = RemuxRequest {
            input_fd: in_f.as_raw_fd(),
            input_hint: "audio_only.m4a",
            output_fd: out_f.as_raw_fd(),
            output_format: Some("ipod"),
            output_hint: "audio_trimmed.m4a",
            keep_indices: &[0],
            track_overrides: &[],
        };
        remux_range_fd(&req, 1_000_000, 4_000_000, None, |_| {}).expect("audio-only trim succeeds");
    }
    let a_info = inspect_path(&trimmed_m4a).expect("probe audio_trimmed.m4a");
    assert!(
        a_info.duration_us >= 2_600_000 && a_info.duration_us <= 3_400_000,
        "expected ~3s trimmed audio, got {} us",
        a_info.duration_us
    );

    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn lossless_merge_video_audio_chapters_and_mismatch_detection() {
    use llme_core::{
        evaluate_merge_compatibility, merge_fds, plan_merge_output, MergeClipInput, MergeRequest,
    };
    use std::os::fd::AsRawFd;

    let dir = temp_test_dir("merge_e2e");
    let part1 = dir.join("clip_01.mkv");
    let part2 = dir.join("clip_02.mkv");
    let bad_res = dir.join("clip_mismatch.mkv");

    for (out, freq, size) in [
        (&part1, "440", "320x240"),
        (&part2, "520", "320x240"),
        (&bad_res, "440", "160x120"),
    ] {
        let st = Command::new("ffmpeg")
            .args([
                "-nostdin",
                "-y",
                "-hide_banner",
                "-loglevel",
                "error",
                "-f",
                "lavfi",
                "-i",
                &format!("testsrc2=size={size}:rate=30:duration=3"),
                "-f",
                "lavfi",
                "-i",
                &format!("sine=frequency={freq}:sample_rate=48000:duration=3"),
                "-c:v",
                "libx264",
                "-g",
                "30",
                "-c:a",
                "aac",
                out.to_str().unwrap(),
            ])
            .status()
            .expect("ffmpeg must be installed");
        assert!(st.success(), "failed generating {:?}", out);
    }

    let i1 = inspect_path(&part1).unwrap();
    let i2 = inspect_path(&part2).unwrap();
    let ib = inspect_path(&bad_res).unwrap();

    // 1. Compatibility validator accepts matching pair and flags mismatched resolution
    let ok_compat = evaluate_merge_compatibility(&[i1.clone(), i2.clone()], None);
    assert!(ok_compat.is_ready);
    assert_eq!(ok_compat.incompatible_count, 0);
    assert!(ok_compat.has_video);

    let bad_compat = evaluate_merge_compatibility(&[i1.clone(), i2.clone(), ib], None);
    assert!(!bad_compat.is_ready);
    assert_eq!(bad_compat.incompatible_count, 1);
    assert!(!bad_compat.clip_checks[2].is_compatible);
    assert!(bad_compat.clip_checks[2]
        .reasons
        .iter()
        .any(|r| r.contains("Resolution")));

    let plan = plan_merge_output(&i1, None);
    assert_eq!(plan.base_name, "clip_01_merged");
    assert_eq!(plan.extension, "mkv");

    // 2. Lossless merge with auto-chapters + monotonic 0..100% progress
    let merged_mkv = dir.join("clip_01_merged.mkv");
    {
        let f1 = fs::File::open(&part1).unwrap();
        let f2 = fs::File::open(&part2).unwrap();
        let out_f = fs::File::create(&merged_mkv).unwrap();
        let inputs = vec![
            MergeClipInput {
                input_fd: f1.as_raw_fd(),
                input_hint: "clip_01.mkv".to_string(),
                chapter_title: Some("Opening Part".to_string()),
            },
            MergeClipInput {
                input_fd: f2.as_raw_fd(),
                input_hint: "clip_02.mkv".to_string(),
                chapter_title: Some("Second Part".to_string()),
            },
        ];
        let req = MergeRequest {
            inputs: &inputs,
            output_fd: out_f.as_raw_fd(),
            output_format: Some("matroska"),
            output_hint: "clip_01_merged.mkv",
            create_chapters: true,
        };
        let mut last_pct = -1.0f64;
        let stats = merge_fds(&req, None, |u| {
            assert!(u.progress_pct + 1e-9 >= last_pct);
            last_pct = u.progress_pct;
        })
        .expect("lossless merge succeeds");
        assert!(stats.packets_copied > 50);
        assert!((last_pct - 100.0).abs() < 1e-6);
    }

    let merged_info = inspect_path(&merged_mkv).expect("probe merged mkv");
    assert_eq!(merged_info.video_count(), 1);
    assert_eq!(merged_info.audio_count(), 1);
    assert!(
        merged_info.duration_us >= 5_200_000 && merged_info.duration_us <= 6_800_000,
        "expected ~6s merged video, got {} us",
        merged_info.duration_us
    );
    assert_eq!(merged_info.chapters.len(), 2);
    assert_eq!(merged_info.chapters[0].title, "Opening Part");
    assert_eq!(merged_info.chapters[1].title, "Second Part");

    // 3. Audio-only lossless merge (2s + 2s -> ~4s)
    let a1 = dir.join("pod_1.m4a");
    let a2 = dir.join("pod_2.m4a");
    for (out, freq) in [(&a1, "440"), (&a2, "660")] {
        let st = Command::new("ffmpeg")
            .args([
                "-nostdin",
                "-y",
                "-hide_banner",
                "-loglevel",
                "error",
                "-f",
                "lavfi",
                "-i",
                &format!("sine=frequency={freq}:sample_rate=48000:duration=2"),
                "-c:a",
                "aac",
                out.to_str().unwrap(),
            ])
            .status()
            .unwrap();
        assert!(st.success());
    }
    let merged_m4a = dir.join("pod_merged.m4a");
    {
        let f1 = fs::File::open(&a1).unwrap();
        let f2 = fs::File::open(&a2).unwrap();
        let out_f = fs::File::create(&merged_m4a).unwrap();
        let inputs = vec![
            MergeClipInput {
                input_fd: f1.as_raw_fd(),
                input_hint: "pod_1.m4a".to_string(),
                chapter_title: None,
            },
            MergeClipInput {
                input_fd: f2.as_raw_fd(),
                input_hint: "pod_2.m4a".to_string(),
                chapter_title: None,
            },
        ];
        let req = MergeRequest {
            inputs: &inputs,
            output_fd: out_f.as_raw_fd(),
            output_format: Some("ipod"),
            output_hint: "pod_merged.m4a",
            create_chapters: false,
        };
        merge_fds(&req, None, |_| {}).expect("audio-only merge succeeds");
    }
    let ma_info = inspect_path(&merged_m4a).expect("probe merged m4a");
    assert_eq!(ma_info.audio_count(), 1);
    assert!(
        ma_info.duration_us >= 3_400_000 && ma_info.duration_us <= 4_600_000,
        "expected ~4s merged audio, got {} us",
        ma_info.duration_us
    );

    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn primary_track_metadata_editing_mkv_and_mp4_normalization() {
    use llme_core::{
        normalize_language_for_container, remux_fd, RemuxRequest, TrackKind, TrackMetaOverride,
    };
    use std::os::fd::AsRawFd;

    // 1. Unit check: lowercase + MP4 2-letter -> 3-letter auto normalization
    assert_eq!(normalize_language_for_container("HIN", Some("mkv")), "hin");
    assert_eq!(normalize_language_for_container("HI", Some("mkv")), "hi");
    assert_eq!(normalize_language_for_container("hi", Some("mp4")), "hin");
    assert_eq!(normalize_language_for_container("mr", Some("mov")), "mar");

    let dir = temp_test_dir("primary_meta_e2e");
    let src_mkv = dir.join("source.mkv");
    let sub_srt = dir.join("eng.srt");
    fs::write(&sub_srt, "1\n00:00:00,200 --> 00:00:01,500\nHello world\n").unwrap();

    // Create MKV with 1 video + 2 audio + 1 subtitle
    let st = Command::new("ffmpeg")
        .args([
            "-nostdin",
            "-y",
            "-hide_banner",
            "-loglevel",
            "error",
            "-f",
            "lavfi",
            "-i",
            "testsrc2=size=320x240:rate=24:duration=2",
            "-f",
            "lavfi",
            "-i",
            "sine=frequency=440:sample_rate=48000:duration=2",
            "-f",
            "lavfi",
            "-i",
            "sine=frequency=660:sample_rate=48000:duration=2",
            "-i",
            sub_srt.to_str().unwrap(),
            "-map",
            "0:v",
            "-map",
            "1:a",
            "-map",
            "2:a",
            "-map",
            "3:s",
            "-c:v",
            "libx264",
            "-c:a",
            "aac",
            "-c:s",
            "subrip",
            "-metadata:s:a:0",
            "title=Original English",
            "-metadata:s:a:0",
            "language=eng",
            "-metadata:s:a:1",
            "title=Track Two",
            "-metadata:s:a:1",
            "language=und",
            "-disposition:a:0",
            "default",
            "-disposition:a:1",
            "0",
            "-disposition:s:0",
            "0",
            src_mkv.to_str().unwrap(),
        ])
        .status()
        .expect("ffmpeg must be installed");
    assert!(st.success());

    let src_info = inspect_path(&src_mkv).unwrap();
    let keep: Vec<i32> = src_info.tracks.iter().map(|t| t.stream_index).collect();
    let a0 = src_info
        .tracks
        .iter()
        .find(|t| t.kind == TrackKind::Audio)
        .unwrap()
        .stream_index;
    let a1 = src_info
        .tracks
        .iter()
        .filter(|t| t.kind == TrackKind::Audio)
        .nth(1)
        .unwrap()
        .stream_index;
    let s0 = src_info
        .tracks
        .iter()
        .find(|t| t.kind == TrackKind::Subtitle)
        .unwrap()
        .stream_index;

    // 2. MKV lossless metadata edit: clear a0 title + turn off Default; set a1 Hindi + Default ON; set s0 Forced ON
    let out_mkv = dir.join("edited.mkv");
    {
        let in_f = fs::File::open(&src_mkv).unwrap();
        let out_f = fs::File::create(&out_mkv).unwrap();
        let overrides = vec![
            TrackMetaOverride {
                stream_index: a0,
                title: Some(String::new()), // clear title
                language: Some("eng".to_string()),
                set_default: Some(false),
                set_forced: Some(false),
            },
            TrackMetaOverride {
                stream_index: a1,
                title: Some("Hindi Studio".to_string()),
                language: Some("hin".to_string()),
                set_default: Some(true),
                set_forced: Some(false),
            },
            TrackMetaOverride {
                stream_index: s0,
                title: Some("Hindi Forced".to_string()),
                language: Some("hin".to_string()),
                set_default: Some(false),
                set_forced: Some(true),
            },
        ];
        let req = RemuxRequest {
            input_fd: in_f.as_raw_fd(),
            input_hint: "source.mkv",
            output_fd: out_f.as_raw_fd(),
            output_format: Some("matroska"),
            output_hint: "edited.mkv",
            keep_indices: &keep,
            track_overrides: &overrides,
        };
        remux_fd(&req, None, |_| {}).expect("mkv metadata remux succeeds");
    }

    let ed_mkv = inspect_path(&out_mkv).unwrap();
    let ed_audios: Vec<_> = ed_mkv
        .tracks
        .iter()
        .filter(|t| t.kind == TrackKind::Audio)
        .collect();
    let ed_sub = ed_mkv
        .tracks
        .iter()
        .find(|t| t.kind == TrackKind::Subtitle)
        .unwrap();

    assert_eq!(ed_audios[0].title, "");
    assert_eq!(ed_audios[0].language, "eng");
    assert!(!ed_audios[0].is_default);

    assert_eq!(ed_audios[1].title, "Hindi Studio");
    assert_eq!(ed_audios[1].language, "hin");
    assert!(ed_audios[1].is_default);

    assert_eq!(ed_sub.title, "Hindi Forced");
    assert_eq!(ed_sub.language, "hin");
    assert!(!ed_sub.is_default);
    assert!(ed_sub.is_forced);

    // 3. MP4 remux with 2-letter "hi" auto-normalized to 3-letter "hin"
    let v0 = src_info
        .tracks
        .iter()
        .find(|t| t.kind == TrackKind::Video)
        .unwrap()
        .stream_index;
    let out_mp4 = dir.join("edited.mp4");
    {
        let in_f = fs::File::open(&src_mkv).unwrap();
        let out_f = fs::File::create(&out_mp4).unwrap();
        let overrides = vec![TrackMetaOverride {
            stream_index: a1,
            title: Some("Hindi Dub".to_string()),
            language: Some("hi".to_string()),
            set_default: Some(true),
            set_forced: None,
        }];
        let req = RemuxRequest {
            input_fd: in_f.as_raw_fd(),
            input_hint: "source.mkv",
            output_fd: out_f.as_raw_fd(),
            output_format: Some("mp4"),
            output_hint: "edited.mp4",
            keep_indices: &[v0, a1],
            track_overrides: &overrides,
        };
        remux_fd(&req, None, |_| {}).expect("mp4 metadata remux succeeds");
    }
    let ed_mp4 = inspect_path(&out_mp4).unwrap();
    let mp4_audio = ed_mp4
        .tracks
        .iter()
        .find(|t| t.kind == TrackKind::Audio)
        .unwrap();
    assert_eq!(mp4_audio.language, "hin");

    let _ = fs::remove_dir_all(&dir);
}
