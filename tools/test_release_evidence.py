import json
from pathlib import Path
import tempfile
import unittest

from release_evidence import RUNTIMES, digest, evidence_release, package_evidence, verify


class ReleaseEvidenceTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        root = Path(temporary.name)
        self.dist, self.receipts = root / "dist", root / "receipts"
        self.dist.mkdir()
        self.receipts.mkdir()
        self.revision = "a" * 40
        self.manifest = {"version": "1.0.0", "channel": "BETA", "platforms": {}}
        for platform in RUNTIMES:
            package = self.dist / f"{platform}.bin"
            package.write_bytes(platform.encode())
            self.manifest["platforms"][platform] = {
                "downloadUrl": f"https://example.com/{package.name}",
                "sha256": digest(package), "sizeBytes": package.stat().st_size,
            }
        self.write_manifest()
        (self.dist / "publication-report.json").write_text(json.dumps({
            "desktopVersion": "1.0.0", "channel": "BETA", "applicationJarSha256": "b" * 64,
        }))
        release, platforms = evidence_release(self.dist, self.revision)
        for platform, asset in platforms.items():
            self.file(platform).write_text(json.dumps(release | package_evidence(platform, asset)))

    def file(self, platform):
        return self.receipts / f"{platform}.json"

    def write_manifest(self):
        (self.dist / "update-manifest.json").write_text(json.dumps(self.manifest))

    def verify(self):
        return verify(self.dist, self.receipts, self.revision)

    def test_complete_evidence_for_same_candidate(self):
        result = self.verify()
        self.assertEqual(result["channel"], "BETA")
        self.assertEqual({item["platform"] for item in result["platforms"]}, set(RUNTIMES))

    def test_rejects_incomplete_matrix(self):
        self.file("macos-x64").unlink()
        with self.assertRaisesRegex(ValueError, "cinco recibos"):
            self.verify()

    def test_rejects_evidence_from_another_revision_package_or_runtime(self):
        path = self.file("windows-x64")
        original = json.loads(path.read_text())
        for key, value in (
            ("revision", "c" * 40), ("version", "1.0.1"), ("channel", "STABLE"),
            ("packageSha256", "d" * 64), ("applicationJarSha256", "e" * 64),
            ("graphicalRuntime", "bundled"), ("passedChecks", ["bundled-launch"]),
        ):
            with self.subTest(key=key):
                path.write_text(json.dumps(original | {key: value}))
                with self.assertRaisesRegex(ValueError, "windows-x64"):
                    self.verify()

    def test_rejects_candidate_that_changed_after_verification(self):
        (self.dist / "linux-arm64.bin").write_bytes(b"changed")
        with self.assertRaisesRegex(ValueError, "linux-arm64"):
            self.verify()

    def test_rejects_a_different_manifest_even_with_same_packages(self):
        self.manifest["notes"] = "Another manifest"
        self.write_manifest()
        with self.assertRaisesRegex(ValueError, "no coincide"):
            self.verify()

    def test_keeps_evidence_when_git_changes_json_line_endings(self):
        formatted = json.dumps(self.manifest, indent=2).replace("\n", "\r\n").encode()
        (self.dist / "update-manifest.json").write_bytes(formatted)
        self.assertEqual(self.verify()["version"], "1.0.0")


if __name__ == "__main__":
    unittest.main()
