"""Static checks for the native payload that actually ships inside each LLME APK."""
import hashlib
import os
from pathlib import Path
import re
import struct
import subprocess
import tempfile
import zipfile

PAGE = 16 * 1024
PREFIX = "lib/arm64-v8a/"
FFMPEG = {"libavcodec.so", "libavformat.so", "libavutil.so"}
LIBRARIES = FFMPEG | {
    "libllme_ffi.so", "libjnidispatch.so",
    "libandroidx.graphics.path.so", "libdatastore_shared_counter.so",
}
PLATFORM = {"libandroid.so", "libc.so", "libdl.so", "liblog.so", "libm.so", "libz.so"}
REQUIRED_LINKS = {
    "libllme_ffi.so": FFMPEG,
    "libavformat.so": {"libavcodec.so", "libavutil.so"},
    "libavcodec.so": {"libavutil.so"},
}
PHDR = struct.Struct("<II6Q")
PT_LOAD, PT_GNU_RELRO, PF_W = 1, 0x6474E552, 2


def check_segments(data):
    if (len(data) < 64 or data[:6] != b"\x7fELF\x02\x01"
            or struct.unpack_from("<HH", data, 16) != (3, 183)):
        raise ValueError("expected a little-endian AArch64 ELF64 shared object")
    offset, = struct.unpack_from("<Q", data, 32)
    stride, count = struct.unpack_from("<HH", data, 54)
    if stride != PHDR.size or not count or offset < 64 or offset + count * stride > len(data):
        raise ValueError("invalid ELF program header table")

    writable, relro = [], []
    for i in range(count):
        kind, flags, pos, addr, _, filesz, size, align = PHDR.unpack_from(data, offset + i * stride)
        if kind == PT_LOAD:
            if filesz > size or pos + filesz > len(data):
                raise ValueError("truncated LOAD segment")
            if align < PAGE or align & (align - 1) or (pos - addr) % align:
                raise ValueError(f"invalid 16 KB LOAD alignment at {addr:#x}")
            if flags & PF_W and size:
                writable.append((addr, addr + size))
        elif kind == PT_GNU_RELRO:
            relro.append((addr, addr + size))

    if not writable or len(relro) != 1:
        raise ValueError("expected writable LOAD and one GNU_RELRO segment")
    start, end = relro[0]
    if end <= start or not any(lo <= start < hi and end <= (hi + PAGE - 1) // PAGE * PAGE
                               for lo, hi in writable):
        raise ValueError("invalid GNU_RELRO range")

    # Protecting whole pages is safe across padding, but must leave other
    # writable bytes accessible, even when they belong to a second LOAD.
    first = start // PAGE * PAGE
    limit = (end + PAGE - 1) // PAGE * PAGE
    for lo, hi in writable:
        if max(first, lo) < min(start, hi) or max(end, lo) < min(limit, hi):
            raise ValueError(f"16 KB RELRO {start:#x}..{end:#x} overlaps writable data "
                             f"in LOAD {lo:#x}..{hi:#x}")


def check_links(name, dynamic):
    def tags(tag):
        values = re.findall(rf"\({tag}\)[^\n\[]*\[([^\]\n]+)\]", dynamic)
        if len(values) != dynamic.count(f"({tag})"):
            raise ValueError(f"unreadable {tag} entry")
        return values

    sonames = tags("SONAME")
    if name in FFMPEG and sonames != [name]:
        raise ValueError(f"unexpected FFmpeg SONAME {sonames}")
    needed = set(tags("NEEDED"))
    if not needed:
        raise ValueError("missing dynamic dependencies")
    unknown = needed - LIBRARIES - PLATFORM
    missing = REQUIRED_LINKS.get(name, set()) - needed
    if unknown or missing:
        raise ValueError(f"NEEDED unresolved={sorted(unknown)} missing={sorted(missing)}")


def check_entry(raw, entry):
    # ZIP alignment depends on the local extra field, which may differ from
    # the central directory. Keep the Android SDK zipalign check as well.
    raw.seek(entry.header_offset + 26)
    filename, extra = struct.unpack("<HH", raw.read(4))
    offset = entry.header_offset + 30 + filename + extra
    if entry.compress_type != zipfile.ZIP_STORED or offset % PAGE:
        raise ValueError(f"expected uncompressed, 16 KB aligned ZIP data at {offset:#x}")


def inspect_native(archive):
    names = [n for n in archive.namelist() if n.endswith(".so")]
    expected = {PREFIX + name for name in LIBRARIES}
    if len(names) != len(set(names)):
        raise ValueError("duplicate native library")
    if set(names) != expected:
        raise ValueError(f"ARM64 libraries missing={sorted(expected - set(names))} "
                         f"unexpected={sorted(set(names) - expected)}")

    hashes = {}
    with tempfile.TemporaryDirectory() as tmp, open(archive.filename, "rb") as raw:
        library = Path(tmp) / "library.so"
        for path in sorted(names):
            try:
                check_entry(raw, archive.getinfo(path))
                data = archive.read(path)
                check_segments(data)
                library.write_bytes(data)
                result = subprocess.run(["readelf", "-dW", library], check=True, timeout=15,
                                        env=dict(os.environ, LC_ALL="C"), text=True, capture_output=True)
                if result.stderr:
                    raise ValueError(f"readelf diagnostic: {result.stderr.strip()}")
                check_links(path.removeprefix(PREFIX), result.stdout)
            except (ValueError, OSError, subprocess.SubprocessError, struct.error) as error:
                raise ValueError(f"{path}: {error}") from error
            hashes[path] = hashlib.sha256(data).hexdigest()
    return hashes
