use llme_core::{
    ffmpeg_version, format_bytes, format_mediainfo_report, inspect_path, plan_extract_output,
    plan_remux_output, remux_path, resolve_duplicate_name,
};
use std::env;
use std::fs;
use std::path::Path;
use std::process::ExitCode;

fn print_usage() {
    eprintln!("LLME CLI Test Bench");
    eprintln!("  llme-cli version");
    eprintln!("  llme-cli info [--hide-path] <input_file>");
    eprintln!("  llme-cli remux <input_file> <output_dir> <idx1,idx2,...>");
    eprintln!("  llme-cli extract <input_file> <track_index> <output_dir>");
}

fn list_dir_names(dir: &Path) -> Vec<String> {
    fs::read_dir(dir)
        .ok()
        .into_iter()
        .flatten()
        .filter_map(|e| e.ok()?.file_name().into_string().ok())
        .collect()
}

fn main() -> ExitCode {
    let args: Vec<String> = env::args().skip(1).collect();
    if args.is_empty() {
        print_usage();
        return ExitCode::FAILURE;
    }

    match args[0].as_str() {
        "version" => {
            println!(
                "llme-cli {} (FFmpeg {})",
                env!("CARGO_PKG_VERSION"),
                ffmpeg_version()
            );
            ExitCode::SUCCESS
        }
        "info" => {
            let mut hide_path = false;
            let mut target = None;
            for arg in args.iter().skip(1) {
                if arg == "--hide-path" {
                    hide_path = true;
                } else {
                    target = Some(arg.as_str());
                }
            }
            let Some(p) = target else {
                print_usage();
                return ExitCode::FAILURE;
            };
            match inspect_path(Path::new(p)) {
                Ok(info) => {
                    println!("{}", format_mediainfo_report(&info, Some(p), hide_path));
                    ExitCode::SUCCESS
                }
                Err(e) => {
                    eprintln!("ERROR: {e}");
                    ExitCode::FAILURE
                }
            }
        }
        "remux" if args.len() >= 4 => {
            let in_path = Path::new(&args[1]);
            let out_dir = Path::new(&args[2]);
            let indices: Result<Vec<i32>, _> = args[3]
                .split(',')
                .map(|s| s.trim().parse::<i32>())
                .collect();
            let Ok(keep) = indices else {
                eprintln!("ERROR: Invalid track indices list");
                return ExitCode::FAILURE;
            };
            let info = match inspect_path(in_path) {
                Ok(i) => i,
                Err(e) => {
                    eprintln!("ERROR: {e}");
                    return ExitCode::FAILURE;
                }
            };
            let plan = plan_remux_output(&info, &keep);
            let sub_dir = out_dir.join(plan.auto_folder.dir_name());
            if let Err(e) = fs::create_dir_all(&sub_dir) {
                eprintln!("ERROR: {e}");
                return ExitCode::FAILURE;
            }
            let existing = list_dir_names(&sub_dir);
            let dup =
                resolve_duplicate_name(&existing, &plan.base_name, &plan.extension, true, true);
            if let Some(ref rename_to) = dup.rename_existing_to {
                let old_path = sub_dir.join(format!("{}.{}", plan.base_name, plan.extension));
                let _ = fs::rename(&old_path, sub_dir.join(rename_to));
            }
            let out_path = sub_dir.join(&dup.target_filename);
            match remux_path(
                in_path,
                &out_path,
                Some(&plan.muxer_format),
                &keep,
                None,
                |p| {
                    eprint!(
                        "\rProgress: {:5.1}% ({} pkts)",
                        p.progress_pct, p.packets_copied
                    );
                },
            ) {
                Ok(stats) => {
                    eprintln!();
                    println!(
                        "SAVED: {} ({}, {} packets)",
                        out_path.display(),
                        format_bytes(stats.bytes_written as i64),
                        stats.packets_copied
                    );
                    ExitCode::SUCCESS
                }
                Err(e) => {
                    eprintln!("\nERROR: {e}");
                    ExitCode::FAILURE
                }
            }
        }
        "extract" if args.len() >= 4 => {
            let in_path = Path::new(&args[1]);
            let Ok(idx) = args[2].parse::<i32>() else {
                eprintln!("ERROR: Invalid track index");
                return ExitCode::FAILURE;
            };
            let out_dir = Path::new(&args[3]);
            let info = match inspect_path(in_path) {
                Ok(i) => i,
                Err(e) => {
                    eprintln!("ERROR: {e}");
                    return ExitCode::FAILURE;
                }
            };
            let Some(track) = info.tracks.iter().find(|t| t.stream_index == idx) else {
                eprintln!("ERROR: Track index {idx} not found");
                return ExitCode::FAILURE;
            };
            let plan = plan_extract_output(&info, track);
            let sub_dir = out_dir.join(plan.auto_folder.dir_name());
            if let Err(e) = fs::create_dir_all(&sub_dir) {
                eprintln!("ERROR: {e}");
                return ExitCode::FAILURE;
            }
            let existing = list_dir_names(&sub_dir);
            let dup =
                resolve_duplicate_name(&existing, &plan.base_name, &plan.extension, true, true);
            if let Some(ref rename_to) = dup.rename_existing_to {
                let old_path = sub_dir.join(format!("{}.{}", plan.base_name, plan.extension));
                let _ = fs::rename(&old_path, sub_dir.join(rename_to));
            }
            let out_path = sub_dir.join(&dup.target_filename);
            match remux_path(
                in_path,
                &out_path,
                Some(&plan.muxer_format),
                &[idx],
                None,
                |_| {},
            ) {
                Ok(stats) => {
                    println!(
                        "EXTRACTED: {} ({}, {} packets)",
                        out_path.display(),
                        format_bytes(stats.bytes_written as i64),
                        stats.packets_copied
                    );
                    ExitCode::SUCCESS
                }
                Err(e) => {
                    eprintln!("ERROR: {e}");
                    ExitCode::FAILURE
                }
            }
        }
        _ => {
            print_usage();
            ExitCode::FAILURE
        }
    }
}
