"""Run the JVM logic tests and publication/build input tests without any APK."""

import argparse
from pathlib import Path
from subprocess import run
import sys
from tempfile import TemporaryDirectory

sys.dont_write_bytecode = True
from build import executable, ROOT


JAVA_SUPPORT = {
    "AdaptiveRoute", "CoverLanes", "DailyOrder", "DailyPolicy", "EdgeGesture", "FeedBatches", "FeedCursor",
    "FeedThumb", "ImageRoutePolicy", "ImageScheduling", "LaneTakeoverOrder", "MangaSizeModel", "PageGroupLimits",
    "PageGroupPlan", "PriorityImageSlots", "PrivacyWindowState", "RequestEpoch", "RollingGroupReservations",
}


def test(java_home):
    run([sys.executable, "-B", "-m", "unittest", "discover", "-s", "tests", "-v"], cwd=ROOT, check=True)
    support = sorted(file for file in (ROOT / "src").rglob("*.java") if file.stem in JAVA_SUPPORT)
    if len(support) != len(JAVA_SUPPORT):
        raise ValueError("JVM test source list does not match the repository")
    tests = sorted((ROOT / "tests/java").glob("*.java"))
    if not tests:
        raise ValueError("JVM tests missing")
    with TemporaryDirectory(prefix="jmread-tests-") as work:
        run([executable("javac", java_home), "--release", "11", "-encoding", "UTF-8", "-d", work,
             *map(str, support + tests)], cwd=ROOT, check=True)
        for fixture in tests:
            run([executable("java", java_home), "-cp", work, "com.local.litereader.perf." + fixture.stem], cwd=ROOT, check=True)
    print(f"PASS {len(tests)} JVM test programs")


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--java-home", type=Path)
    test(p.parse_args().java_home)
