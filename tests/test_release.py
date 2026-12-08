import copy
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import unittest


sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
from overlay import apply_overlay, digest
from verify_release import problems, public_name


class ReleaseTests(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.file = self.root / "AndroidManifest.xml"
        self.file.write_bytes(b"old\r\nlast\r\n")
        self.entry = {"path": "AndroidManifest.xml", "before": digest(b"old\nlast\n"),
                      "after": digest(b"new\nlast\n"), "edits": [[0, 1, "new\n"]]}

    def apply(self, edits):
        apply_overlay(self.root, {"format": 1, "files": edits})

    def test_normalizes_input_with_checked_output(self):
        self.apply([self.entry])
        self.assertEqual(self.file.read_bytes(), b"new\nlast\n")

    def test_bad_overlay_is_rejected_before_writing(self):
        bad = {"path": "smali/a/Added.smali", "before": None, "after": digest(b"good"), "edits": [[0, 0, "bad"]]}
        with self.assertRaisesRegex(ValueError, "Output fingerprint mismatch"):
            self.apply([self.entry, bad])
        self.assertEqual(self.file.read_bytes(), b"old\r\nlast\r\n")

    def test_rejects_input_mismatch_and_traversal(self):
        entry = copy.deepcopy(self.entry)
        entry["before"] = digest(b"wrong")
        with self.assertRaisesRegex(ValueError, "Input fingerprint mismatch"):
            self.apply([entry])
        entry["path"] = "smali/../Outside.smali"
        with self.assertRaisesRegex(ValueError, "Unexpected"):
            self.apply([entry])

    def test_catches_forced_artifacts_and_embedded_credentials(self):
        for inadmissible in ("debug.p12", "dist/out.apk", "data/prefs.xml", "scripts/debug.pfx", "../leak.java", "original/META-INF/SIGNATURE.RSA"):
            self.assertFalse(public_name(inadmissible))
        fake = ("gh" + "p_" + "x" * 40).encode()
        self.assertTrue(list(problems("src/sample/Example.java", fake)))
        self.assertFalse(list(problems("src/sample/Example.java", b"package example;")))


if __name__ == "__main__":
    unittest.main()
