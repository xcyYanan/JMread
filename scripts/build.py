"""Build an unsigned JMread APK without bundling keys, tools or a base APK."""

import argparse
from hashlib import sha256
import os
from pathlib import Path, PurePosixPath
import re
import shutil
from subprocess import run
import sys
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZIP_DEFLATED

sys.dont_write_bytecode = True

from align import align
from overlay import apply_overlay, load


ROOT = Path(__file__).resolve().parents[1]
MANIFEST = ROOT / "patches/overlay.json"


def executable(name, java_home=None):
    java_home = java_home or os.environ.get("JAVA_HOME")
    executable_name = name + (".exe" if os.name == "nt" else "")
    result = (Path(java_home) / "bin" / executable_name) if java_home else shutil.which(executable_name)
    if result is None or not Path(result).is_file():
        raise FileNotFoundError(f"JDK executable not found: {name}")
    return str(Path(result).resolve())


def fingerprint(path):
    check = sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            check.update(chunk)
    return check.hexdigest()


def staged_inputs(root, extension):
    paths = sorted(root.rglob(f"*.{extension}"))
    if not paths or any(path.is_symlink() or path.resolve() != path for path in paths):
        raise ValueError(f"Expected regular .{extension} files under {root.name}")
    return [str(path) for path in paths]


def check_unsigned(path):
    with ZipFile(path) as apk:
        names = set(apk.namelist())
        if not {"AndroidManifest.xml", "resources.arsc", "classes.dex", "classes2.dex"} <= names:
            raise ValueError("Rebuilt APK is missing Android metadata or DEX")
        for name in names:
            item = PurePosixPath(name)
            if name.startswith("META-INF/") and (
                item.name.upper() == "MANIFEST.MF" or item.suffix.lower() in {".sf", ".rsa", ".dsa", ".ec"}
            ):
                raise ValueError(f"Unexpected signing metadata in unsigned APK: {name}")
        if apk.testzip() is not None:
            raise ValueError("Rebuilt APK failed ZIP CRC verification")
    with path.open("rb") as data:
        data.seek(max(0, path.stat().st_size - 65557))
        end = data.read()
        start = end.rfind(b"PK\x05\x06")
        if start < 0:
            raise ValueError("APK ZIP end record missing")
        central = int.from_bytes(end[start+16:start+20], "little")
        if central < 16:
            raise ValueError("APK central directory offset invalid")
        data.seek(central - 16)
        if data.read(16) == b"APK Sig Block 42":
            raise ValueError("Unexpected APK signing block")


def build(args):
    inputs = {name: getattr(args, name).resolve(strict=True) for name in ("base_apk", "apktool", "d8_jar", "android_jar")}
    if not all(path.is_file() for path in inputs.values()):
        raise ValueError("Build inputs must be files")
    output = args.output.resolve()
    if output.exists():
        raise FileExistsError(f"Refusing to overwrite {output}")
    manifest = load(MANIFEST)
    before = fingerprint(inputs["base_apk"])
    if before != manifest["base_apk_sha256"]:
        raise ValueError("Wrong input APK: supply the original JMread build recorded in docs/BUILD.md")
    jdk = {tool: executable(tool, args.java_home) for tool in ("java", "javac", "jar")}
    with TemporaryDirectory(prefix="jmread-build-", dir=args.work_root) as scratch:
        work = Path(scratch)
        staged_apk = work / "JMread.apk"
        shutil.copyfile(inputs["base_apk"], staged_apk)
        if fingerprint(staged_apk) != before:
            raise ValueError("Local input APK changed during the copy")
        tree = work / "decoded"
        framework = work / "framework"
        tool = [jdk["java"], "-jar", str(inputs["apktool"])]
        run([*tool, "d", "-p", str(framework), "-o", str(tree), str(staged_apk)], cwd=work, check=True)
        apply_overlay(tree, manifest)
        # Apktool does not import its original/ signing material unless requested. Remove it
        # anyway, and strip unneeded VCS metadata from the reconstructed installation artifact.
        original_tree = tree / "original"
        if original_tree.is_dir() and original_tree.resolve().is_relative_to(work.resolve()):
            shutil.rmtree(original_tree)
        (tree / "unknown/META-INF/version-control-info.textproto").unlink(missing_ok=True)
        partial = work / "app-unsigned.apk"
        run([*tool, "b", "-p", str(framework), "-o", str(partial), str(tree)], cwd=work, check=True)

        stubs, classes, dex = (work / part for part in ("stubs", "classes", "dex"))
        for folder in (stubs, classes, dex):
            folder.mkdir()
        common = [jdk["javac"], "--release", "11", "-proc:none", "-encoding", "UTF-8"]
        android = str(inputs["android_jar"])
        run([*common, "-cp", android, "-d", str(stubs), *staged_inputs(ROOT / "stubs", "java")], cwd=work, check=True)
        stub_jar = work / "stubs.jar"
        run([jdk["jar"], "--create", "--file", str(stub_jar), "-C", str(stubs), "."], cwd=work, check=True)
        run([*common, "-cp", os.pathsep.join((android, str(stub_jar))), "-d", str(classes),
             *staged_inputs(ROOT / "src", "java")], cwd=work, check=True)
        program = work / "jmread.jar"
        run([jdk["jar"], "--create", "--file", str(program), "-C", str(classes), "."], cwd=work, check=True)
        run([jdk["java"], "-cp", str(inputs["d8_jar"]), "com.android.tools.r8.D8", "--release", "--min-api", "26",
             "--output", str(dex), "--classpath", str(stub_jar), str(program)], cwd=work, check=True)
        outputs = list(dex.glob("classes*.dex"))
        if len(outputs) != 1 or outputs[0].name != "classes.dex":
            raise ValueError("Expected exactly one overlay DEX")
        with ZipFile(partial, "a", ZIP_DEFLATED) as apk:
            if any(re.fullmatch(r"classes\d+\.dex", name) for name in apk.namelist()):
                raise ValueError("Base APK unexpectedly already contains secondary DEX")
            apk.write(outputs[0], "classes2.dex")
        final = work / "aligned.apk"
        align(partial, final)
        check_unsigned(final)
        if fingerprint(inputs["base_apk"]) != before:
            raise ValueError("Original APK changed during the build")
        output.parent.mkdir(parents=True, exist_ok=True)
        with final.open("rb") as source, output.open("xb") as target:
            shutil.copyfileobj(source, target)
        if fingerprint(final) != fingerprint(output):
            raise ValueError("Output APK copy checksum mismatch")
    print(f"UNSIGNED: {output}\nSHA-256: {fingerprint(output)}")


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    for name in ("base-apk", "apktool", "d8-jar", "android-jar"):
        p.add_argument("--" + name, required=True, type=Path)
    p.add_argument("--java-home", type=Path)
    p.add_argument("--work-root", type=Path)
    p.add_argument("--output", type=Path, default=ROOT / "dist/JMread-unsigned.apk")
    build(p.parse_args())
