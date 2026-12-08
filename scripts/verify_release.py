"""Audit the export or Git index for artifacts, machine paths and obvious secret formats."""

import argparse
from pathlib import Path, PurePosixPath
import re
from subprocess import check_output


ROOT = Path(__file__).resolve().parents[1]
LOCAL = {".git", ".local", ".tools", ".idea", ".vscode", "build", "dist", "artifacts", "out", "logs", "captures"}
IGNORE_DIR = {"__pycache__", ".pytest_cache"}
FORMATS = {
    b"private key header": rb"-----BEGIN (?:[A-Z0-9 ]+ )?PRIVATE KEY-----",
    b"GitHub token": rb"\b(?:gh[pousr]_[a-zA-Z0-9]{25,}|github_pat_[a-zA-Z0-9_]{20,})\b",
    b"access key": rb"\b(?:AKIA|ASIA)[A-Z0-9]{16}\b",
    b"local home/workspace path": rb"(?i)(?:\b[A-Z]:[\\/]+Users[\\/]+[^\s\"'\\/]+|/(?:Users|home)/[A-Za-z0-9._-]+/|\b[A-Z]:[\\/][^\s\"']*JMread-recovery)",
    b"embedded credential assignment": rb"(?i)\b(?:access[_-]?token|api[_-]?key|client[_-]?secret|storepass|keypass|password)\s*[:=]\s*[\"'][A-Za-z0-9+/._=-]{16,}[\"']",
}


def public_name(name):
    path = PurePosixPath(name)
    if not path.parts or path.as_posix() != name or any(p in {"..", ".git"} for p in path.parts):
        return False
    if name in {".gitignore", ".gitattributes", "README.md", "LICENSE", "LICENSE.md", "LICENSE.txt", "NOTICE", "NOTICE.md"}:
        return True
    if path.parts[0] in {"src", "stubs"}:
        return len(path.parts) >= 2 and path.suffix == ".java"
    if len(path.parts) == 3 and path.parts[:2] == ("tests", "java"):
        return path.suffix == ".java"
    if path.parts[0] in {"scripts", "tests"}:
        return len(path.parts) == 2 and path.suffix == ".py"
    if path.parts[0] == "docs":
        return len(path.parts) == 2 and path.suffix == ".md"
    return name == "patches/overlay.json"


def problems(name, content):
    if not public_name(name):
        yield f"unapproved file: {name}"
        return
    try:
        content.decode("utf-8")
    except UnicodeDecodeError:
        yield f"not UTF-8 text: {name}"
        return
    if b"\x00" in content:
        yield f"binary bytes: {name}"
    for label, pattern in FORMATS.items():
        if re.search(pattern, content):
            yield f"{label.decode()}: {name}"


def worktree(strict):
    for entry in sorted(ROOT.rglob("*")):
        name = entry.relative_to(ROOT)
        if name.parts[0] == ".git":
            continue
        if not strict and (name.parts[0] in LOCAL or any(part in IGNORE_DIR for part in name.parts)):
            continue
        if entry.is_symlink():
            raise ValueError(f"Symbolic link not allowed: {name.as_posix()}")
        if entry.is_file():
            yield name.as_posix(), entry.read_bytes()


def staged():
    paths = check_output(["git", "ls-files", "--stage", "-z"], cwd=ROOT).split(b"\x00")
    for record in filter(None, paths):
        raw, filename = record.split(b"\t", 1)
        mode, object_id, stage = raw.decode("ascii").split()
        name = filename.decode("utf-8")
        if stage != "0" or mode not in {"100644", "100755"}:
            raise ValueError(f"Non-regular or conflicted Git index file: {name}")
        yield name, check_output(["git", "cat-file", "blob", object_id], cwd=ROOT)


def verify(entries, label):
    count = 0
    failures = []
    for name, content in entries:
        count += 1
        failures.extend(problems(name, content))
    if not count:
        raise ValueError(f"Nothing to verify in {label}")
    if failures:
        raise ValueError("\n".join(failures))
    print(f"PASS {label}: {count} allowlisted text files; no key, APK, local-data file or common secret format detected")


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--strict", action="store_true", help="Also reject ignored local files in the working directory")
    p.add_argument("--staged", action="store_true", help="Check actual Git index contents, even for force-added ignored files")
    args = p.parse_args()
    try:
        verify(staged() if args.staged else worktree(args.strict), "Git index" if args.staged else "export directory")
    except ValueError as exc:
        p.exit(1, str(exc) + "\n")
