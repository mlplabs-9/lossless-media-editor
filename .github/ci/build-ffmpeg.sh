#!/usr/bin/env bash
# Build the same thin LGPL libraries for both Android modes. No cache access here.
set -euo pipefail

# FFmpeg 7.1.1 source tarball. Also recorded in Homebrew/homebrew-core at 3c123183323c36d10e111b6d9287b743e4daec79.
sha256=733984395e0dbbe5c046abda2dc49a5544e7e0e1e2366bba849222ae9e3a03b1
work="$RUNNER_TEMP/llme-ffmpeg-source"
mkdir "$work"
cd "$work"
curl --fail --silent --show-error --location --retry 3 --proto '=https' \
  "https://ffmpeg.org/releases/ffmpeg-${FFMPEG_VERSION}.tar.xz" -o ffmpeg.tar.xz
echo "$sha256  ffmpeg.tar.xz" | sha256sum --check -
tar -xf ffmpeg.tar.xz
cd "ffmpeg-$FFMPEG_VERSION"

# Keep the original prefix in the binaries. DESTDIR isolates the actual install.
prefix="$HOME/ffmpeg-android-arm64"
stage="$work/stage$prefix"
./configure --prefix="$prefix" \
  --target-os=android --arch=aarch64 --cpu=armv8-a --enable-cross-compile \
  --cc="$TOOLCHAIN/bin/aarch64-linux-android${ANDROID_API}-clang" \
  --cxx="$TOOLCHAIN/bin/aarch64-linux-android${ANDROID_API}-clang++" \
  --ar="$TOOLCHAIN/bin/llvm-ar" --nm="$TOOLCHAIN/bin/llvm-nm" \
  --ranlib="$TOOLCHAIN/bin/llvm-ranlib" --strip="$TOOLCHAIN/bin/llvm-strip" \
  --sysroot="$TOOLCHAIN/sysroot" \
  --extra-cflags="-O2 -fPIC" --extra-ldflags="-Wl,-z,max-page-size=16384" \
  --enable-shared --disable-static --disable-gpl --disable-nonfree \
  --disable-programs --disable-doc --disable-debug --disable-asm \
  --disable-avdevice --disable-avfilter --disable-swresample --disable-swscale \
  --disable-network --disable-everything --enable-avcodec --enable-avformat \
  --enable-avutil --enable-demuxers --enable-muxers --enable-parsers \
  --enable-bsfs --enable-protocol=file --enable-zlib

# Android loads unversioned names from the APK.
cat <<'MAKEOF' >> ffbuild/config.mak
SLIBNAME_WITH_MAJOR=$(SLIBPREF)$(FULLNAME)-$(LIBMAJOR)$(SLIBSUF)
SLIBNAME_WITH_VERSION=$(SLIBNAME_WITH_MAJOR)
SLIB_INSTALL_NAME=$(SLIBNAME_WITH_MAJOR)
SLIB_INSTALL_LINKS=$(SLIBNAME)
MAKEOF
make -j"$(nproc)"
make install DESTDIR="$work/stage"

# Cache only the headers and three libraries consumed by the native build.
mkdir -p "$FFMPEG_PREFIX/lib"
cp -R "$stage/include" "$FFMPEG_PREFIX/"
for lib in avutil avcodec avformat; do
  cp -L "$stage/lib/lib$lib.so" "$FFMPEG_PREFIX/lib/"
done
