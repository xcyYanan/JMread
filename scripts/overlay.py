"""Apply reviewed line replacements to a freshly decoded local APK."""

from hashlib import sha256
import json
from pathlib import Path, PurePosixPath
import re


def digest(value):
    return sha256(value).hexdigest()


def read_text_bytes(path):
    return path.read_text(encoding="utf-8").encode("utf-8")


def approved_path(path):
    if not isinstance(path, str) or "\\" in path:
        return False
    normalized = PurePosixPath(path)
    return normalized.as_posix() == path and (
        path in {"AndroidManifest.xml", "apktool.yml", "unknown/META-INF/com/android/build/gradle/app-metadata.properties"}
        or re.fullmatch(r"smali/(?:[A-Za-z0-9_$.-]+/)*[A-Za-z0-9_$.-]+\.smali", path) is not None
        and ".." not in normalized.parts
    )


def apply_overlay(root, manifest):
    root = Path(root).resolve(strict=True)
    if manifest.get("format") != 1:
        raise ValueError("Unsupported overlay format")
    prepared = {}
    for entry in manifest["files"]:
        name = entry["path"]
        if not approved_path(name) or name in prepared:
            raise ValueError(f"Unexpected or repeated overlay path: {name}")
        target = root / name
        if target.resolve() != target or not target.is_relative_to(root):
            raise ValueError(f"Overlay cannot follow a link: {name}")
        before = read_text_bytes(target) if target.is_file() else None
        if (digest(before) if before is not None else None) != entry["before"]:
            raise ValueError(f"Input fingerprint mismatch after APK decode: {name}")
        original = before.decode("utf-8").splitlines(keepends=True) if before is not None else []
        out = []
        edge = 0
        for start, delete_count, replacement in entry["edits"]:
            if type(start) is not int or type(delete_count) is not int or not isinstance(replacement, str):
                raise ValueError(f"Invalid overlay edit: {name}")
            if not edge <= start <= start + delete_count <= len(original):
                raise ValueError(f"Overlapping or invalid overlay edit: {name}")
            out.extend(original[edge:start])
            out.append(replacement)
            edge = start + delete_count
        out.extend(original[edge:])
        after = "".join(out).encode("utf-8")
        expected = entry["after"]
        if (expected is not None and digest(after) != expected) or (expected is None and (after or before is None)):
            raise ValueError(f"Output fingerprint mismatch: {name}")
        prepared[name] = (target, after if expected is not None else None)

    # Only write after the full overlay and all source checks pass.
    for target, result in prepared.values():
        if result is None:
            target.unlink()
        else:
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(result)
    print(f"PASS overlay validated and applied: {len(prepared)} files")


def load(path):
    return json.loads(path.read_text(encoding="utf-8"))
