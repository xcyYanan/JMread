"""Align uncompressed entries of the unsigned test APK (no native libs)."""
from copy import copy
from pathlib import Path
import struct
import sys
from zipfile import ZipFile, ZIP_STORED


def verify(path: Path) -> None:
    with ZipFile(path) as apk, path.open("rb") as raw:
        assert apk.getinfo("resources.arsc").compress_type == ZIP_STORED, "compressed resources.arsc"
        assert apk.testzip() is None, "CRC failure"
        for entry in apk.infolist():
            if entry.compress_type == ZIP_STORED:
                raw.seek(entry.header_offset + 26)
                name_size, extra_size = struct.unpack("<HH", raw.read(4))
                assert (entry.header_offset + 30 + name_size + extra_size) % 4 == 0, entry.filename
        print(f"PASS {path.name}: ZIP CRC and all stored entries are 4-byte aligned")


def align(source: Path, dest: Path) -> None:
    with ZipFile(source) as original, ZipFile(dest, "w") as out:
        for item in original.infolist():
            assert not item.filename.startswith("lib/"), "native libraries need page alignment"
            entry = copy(item)
            if entry.compress_type == ZIP_STORED:
                assert entry.filename.isascii(), "unexpected non-ASCII archive member"
                data_offset = out.fp.tell() + 30 + len(entry.filename) + len(entry.extra)
                pad = -data_offset % 4
                if pad:
                    # Preserve the ZIP extra-field structure when padding.
                    entry.extra += struct.pack("<HH", 0xD935, pad) + bytes(pad)
            out.writestr(entry, original.read(item))
    verify(dest)


if __name__ == "__main__":
    if len(sys.argv) == 2:
        verify(Path(sys.argv[1]))
    else:
        align(Path(sys.argv[1]), Path(sys.argv[2]))
