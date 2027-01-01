"""Exercise the APK gate with synthetic layouts and no build artifacts or SDK."""
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parent))
import native_apk as native


def shared_object(start=0x2BB98, protected=0x2C000, end=0x2CA80, align=16384):
    # Only the headers are needed. Model the JNA writable mapping and its RELRO.
    header = bytearray(64)
    header[:6] = b"\x7fELF\x02\x01"
    struct.pack_into("<HH", header, 16, 3, 183)
    struct.pack_into("<Q", header, 32, 64)
    struct.pack_into("<HH", header, 54, 56, 2)
    offset = start % 16384
    load = struct.pack("<II6Q", 1, 6, offset, start, 0, 0, end - start, align)
    relro = struct.pack("<II6Q", 0x6474E552, 4, offset, start, 0, 0, protected - start, 1)
    return (header + load + relro).ljust(16384, b"\0")


class NativeTests(unittest.TestCase):
    def test_old_jna_writable_tail(self):
        with self.assertRaisesRegex(ValueError, "RELRO.*0x36000"):
            native.check_segments(shared_object(0x35BA0, 0x36000, 0x36A80))

    def test_fixed_jna_ends_on_boundary(self):
        native.check_segments(shared_object())

    def test_only_padding_after_relro(self):
        native.check_segments(shared_object(0x5C40, 0x6000, 0x5FD0))

    def test_second_writable_load_on_protected_page(self):
        data = shared_object(0x5C40, 0x6000, 0x5FD0)
        struct.pack_into("<H", data, 56, 3)
        struct.pack_into("<II6Q", data, 64 + 2 * 56, 1, 6, 0x2100, 0x6100, 0, 0, 16, 16384)
        with self.assertRaisesRegex(ValueError, "RELRO"):
            native.check_segments(data)

    def test_wrong_abi_and_truncated_headers(self):
        data = shared_object()
        struct.pack_into("<H", data, 18, 62)
        with self.assertRaisesRegex(ValueError, "AArch64"):
            native.check_segments(data)
        with self.assertRaisesRegex(ValueError, "program header"):
            native.check_segments(shared_object()[:100])

    def test_load_alignment_and_congruence(self):
        bad_offset = shared_object()
        struct.pack_into("<Q", bad_offset, 64 + 8, 0)
        for data in (shared_object(align=4096), shared_object(align=24576), bad_offset):
            with self.assertRaisesRegex(ValueError, "LOAD alignment"):
                native.check_segments(data)

    def test_missing_relro(self):
        data = shared_object()
        struct.pack_into("<H", data, 56, 1)
        with self.assertRaisesRegex(ValueError, "GNU_RELRO"):
            native.check_segments(data)

    def test_dynamic_links(self):
        info = ("(SONAME) Library soname: [libavcodec.so]\n"
                "(NEEDED) Shared library: [libavutil.so]\n"
                "(NEEDED) Shared library: [libc.so]\n")
        native.check_links("libavcodec.so", info)
        for bad in (info.replace("libavcodec.so", "libavcodec.so.61"),
                    info.replace("libavutil.so", "libm.so"),
                    info.replace("libc.so", "libunknown.so"), info + "(NEEDED) ???"):
            with self.assertRaises(ValueError):
                native.check_links("libavcodec.so", bad)
        with self.assertRaisesRegex(ValueError, "missing="):
            native.check_links("libllme_ffi.so", "(NEEDED) Shared library: [libavcodec.so]")

    def make_apk(self, names, padding=0, compression=zipfile.ZIP_STORED):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        path = Path(tmp.name) / "test.apk"
        with zipfile.ZipFile(path, "w") as apk:
            for name in sorted(names):
                entry = zipfile.ZipInfo(name)
                extra = 16384 - 30 - len(name) + padding
                entry.extra = struct.pack("<HH", 0xFFFF, extra - 4) + bytes(extra - 4)
                apk.writestr(entry, shared_object(), compress_type=compression)
        return path

    def setUp(self):
        self.paths = {native.PREFIX + n for n in native.LIBRARIES}

    def test_missing_and_unexpected_libraries(self):
        for paths in (self.paths - {native.PREFIX + "libjnidispatch.so"},
                      self.paths | {"lib/x86_64/libllme_ffi.so"}):
            with zipfile.ZipFile(self.make_apk(paths)) as apk:
                with self.assertRaisesRegex(ValueError, "ARM64 libraries"):
                    native.inspect_native(apk)

    def test_compressed_or_unaligned_entry(self):
        for options in (dict(compression=zipfile.ZIP_DEFLATED), dict(padding=1)):
            with zipfile.ZipFile(self.make_apk(self.paths, **options)) as apk:
                with self.assertRaisesRegex(ValueError, "16 KB aligned ZIP"):
                    native.inspect_native(apk)

    def test_readelf_failure_is_fatal(self):
        failure = subprocess.CalledProcessError(1, "readelf")
        with zipfile.ZipFile(self.make_apk(self.paths)) as apk:
            with patch("native_apk.subprocess.run", side_effect=failure):
                with self.assertRaisesRegex(ValueError, "readelf"):
                    native.inspect_native(apk)


if __name__ == "__main__":
    unittest.main()
