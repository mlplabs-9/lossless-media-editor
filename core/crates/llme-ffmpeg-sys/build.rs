use std::env;
use std::path::PathBuf;

fn main() {
    println!("cargo:rerun-if-changed=csrc/llme_ffmpeg.h");
    println!("cargo:rerun-if-changed=csrc/llme_ffmpeg.c");
    println!("cargo:rerun-if-env-changed=FFMPEG_INCLUDE_DIR");
    println!("cargo:rerun-if-env-changed=FFMPEG_LIB_DIR");

    let mut build = cc::Build::new();
    build
        .file("csrc/llme_ffmpeg.c")
        .include("csrc")
        .warnings(true)
        .flag_if_supported("-Wno-unused-parameter");

    let custom_ffmpeg = match (env::var("FFMPEG_INCLUDE_DIR"), env::var("FFMPEG_LIB_DIR")) {
        (Ok(inc), Ok(lib)) if !inc.is_empty() && !lib.is_empty() => {
            build.include(PathBuf::from(&inc));
            Some(lib)
        }
        _ => None,
    };

    if custom_ffmpeg.is_none() {
        for lib_name in ["libavformat", "libavcodec", "libavutil"] {
            let lib = pkg_config::Config::new()
                .probe(lib_name)
                .unwrap_or_else(|e| panic!("Failed to locate {lib_name} via pkg-config: {e}"));
            for path in lib.include_paths {
                build.include(path);
            }
        }
    }

    build.compile("llme_ffmpeg_shim");

    if let Some(lib_dir) = custom_ffmpeg {
        println!("cargo:rustc-link-search=native={lib_dir}");
        println!("cargo:rustc-link-lib=avformat");
        println!("cargo:rustc-link-lib=avcodec");
        println!("cargo:rustc-link-lib=avutil");
    }
}
