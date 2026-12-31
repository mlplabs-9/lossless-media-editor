"""Prepare the Android toolchain and accept only a matching, intact FFmpeg build."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys

BUILD = Path(__file__).with_name("build-ffmpeg.sh")
LIBS = ("avcodec", "avformat", "avutil")
ENV = os.environ


def require(ok, reason):
    if not ok:
        raise SystemExit(reason)


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def cache_key():
    # Changing the recipe (including its source checksum) must invalidate old builds.
    fields = ("RUNNER_OS", "ImageOS", "RUNNER_ARCH", "ANDROID_ABI", "ANDROID_API",
              "NDK_VERSION", "FFMPEG_VERSION")
    values = [ENV[name] for name in fields]
    require(all(values), "Incomplete cache key")
    return "-".join(["llme-ffmpeg-v3", *values, digest(BUILD)])


def prepare():
    sdk = Path(ENV["ANDROID_HOME"])
    ndk = sdk / "ndk" / ENV["NDK_VERSION"]
    props = (ndk / "source.properties").read_text()
    version = re.search(r"(?m)^Pkg\.Revision\s*=\s*(\S+)", props)
    require(version and version[1] == ENV["NDK_VERSION"], "Wrong NDK revision")
    chain = ndk / "toolchains/llvm/prebuilt/linux-x86_64"
    cc = chain / "bin" / f"aarch64-linux-android{ENV['ANDROID_API']}-clang"
    require(ENV["ANDROID_ABI"] == "arm64-v8a", "Unsupported Android ABI")
    require((sdk / "platforms/android-35/android.jar").is_file(), "Missing Android SDK 35")
    print(f"NDK {version[1]} at {ndk}, API {ENV['ANDROID_API']}, ABI {ENV['ANDROID_ABI']}")
    subprocess.run([cc, "--version"], check=True)
    temp = Path(ENV["RUNNER_TEMP"])
    paths = {"TOOLCHAIN": chain, "FFMPEG_PREFIX": temp / "llme-ffmpeg",
             "CARGO_TARGET_DIR": Path(ENV["GITHUB_WORKSPACE"]) / "core/target"}
    if ENV["MODE"] == "cold":
        root = temp / "llme-cold"
        require(not os.path.lexists(root), "Cold build directory already exists")
        root.mkdir()
        for name in ("GRADLE_USER_HOME", "CARGO_HOME", "CARGO_TARGET_DIR", "FFMPEG_PREFIX"):
            path = root / name.lower()
            path.mkdir()
            require(not any(path.iterdir()), f"Expected empty {name}")
            print(f"Empty {name} at {path}")
            paths[name] = path
    else:
        require(ENV["MODE"] == "normal", "Unknown build mode")
        require(not os.path.lexists(paths["FFMPEG_PREFIX"]), "Unexpected FFmpeg directory")
    with open(ENV["GITHUB_ENV"], "a", encoding="utf-8") as out:
        for name, path in paths.items():
            print(f"{name}={path}", file=out)
    with open(ENV["GITHUB_OUTPUT"], "a", encoding="utf-8") as out:
        print(f"key={cache_key()}", file=out)
    print(f"Build mode: {ENV['MODE']}, key: {cache_key()}")


def inventory(root):
    require(root.is_dir() and not root.is_symlink(), "Bad FFmpeg directory")
    files = {}
    for p in sorted(root.rglob("*")):
        require(not p.is_symlink(), "Unexpected symlink in FFmpeg cache")
        if p.is_dir():
            continue
        require(p.is_file() and p.stat().st_size, "Missing or empty FFmpeg data")
        name = p.relative_to(root).as_posix()
        if name != "manifest.json":
            files[name] = digest(p)
    expected = {f"lib/lib{x}.so" for x in LIBS}
    require({f for f in files if not f.startswith("include/")} == expected,
            "Unexpected FFmpeg library set")
    for lib in LIBS:
        require(f"include/lib{lib}/{lib}.h" in files, f"Missing {lib} header")
    return {"key": cache_key(), "files": files}


def verify(root):
    actual = inventory(root)
    require(json.loads((root / "manifest.json").read_text()) == actual,
            "FFmpeg manifest mismatch. Investigate the cache or run cold.")
    for lib in LIBS:
        name = f"lib{lib}.so"
        info = subprocess.check_output(["readelf", "-h", "-d", root / "lib" / name], text=True)
        require(re.search(r"Machine:\s+AArch64\b", info), f"Wrong ABI for {name}")
        require(re.findall(r"\(SONAME\).*?\[(.*?)\]", info) == [name], f"Wrong SONAME for {name}")
        print(name, actual["files"]["lib/" + name])
    print(f"Verified {len(actual['files'])} FFmpeg files")


def ensure(root):
    hit = ENV.get("CACHE_HIT") == "true"
    matched = ENV.get("MATCHED_KEY", "")
    if ENV["MODE"] == "cold":
        require(not hit and not matched and not any(root.iterdir()), "Dirty cold build")
    else:
        require(ENV["MODE"] == "normal", "Unknown build mode")
    if hit:
        require(matched == cache_key(), "Unexpected cache key")
        print("Checking exact FFmpeg cache hit")
    else:
        # Never overlay a fresh build onto a partial restore.
        if ENV["MODE"] == "normal" and os.path.lexists(root):
            root.rename(root.with_name("llme-unused-restore"))
        print("Building FFmpeg from verified source", flush=True)
        subprocess.run(["bash", BUILD], check=True)
        (root / "manifest.json").write_text(json.dumps(inventory(root), sort_keys=True))
    verify(root)


if __name__ == "__main__":
    command, = sys.argv[1:]
    if command == "prepare":
        prepare()
    elif command == "ensure":
        ensure(Path(ENV["FFMPEG_PREFIX"]))
    elif command == "verify":
        verify(Path(ENV["FFMPEG_PREFIX"]))
    else:
        raise SystemExit("Use prepare, ensure or verify")
