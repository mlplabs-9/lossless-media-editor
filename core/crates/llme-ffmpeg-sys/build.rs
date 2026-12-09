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

    if let (Ok(inc), Ok(lib)) = (env::var("FFMPEG_INCLUDE_DIR"), env::var("FFMPEG_LIB_DIR")) {
        build.include(PathBuf::from(inc));
        println!("cargo:rustc-link-search=native={lib}");
        println!("cargo:rustc-link-lib=avformat");
        println!("cargo:rustc-link-lib=avcodec");
        println!("cargo:rustc-link-lib=avutil");
    } else {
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
}
