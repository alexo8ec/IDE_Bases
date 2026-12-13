import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parent.parent
PWSH = shutil.which("pwsh")
DESKTOP = "0.19.214"
ANDROID = "1.2.3"
PLATFORMS = {
    "windows-x64": "win64.zip",
    "linux-x64": "linux-x64.deb",
    "linux-arm64": "linux-arm64.deb",
    "macos-x64": "macos-x64.zip",
    "macos-arm64": "macos-arm64.zip",
}


@unittest.skipUnless(PWSH, "PowerShell is required for promotion tests")
class ReleasePromotionTest(unittest.TestCase):
    def test_desktop_promotion_with_retained_android(self):
        for android_state in ("absent", "valid", "incomplete", "corrupt"):
            with self.subTest(android=android_state), tempfile.TemporaryDirectory() as folder:
                dist = Path(folder)
                self.create_desktop_candidate(dist)
                mobile = dist / "android-update-manifest.json"
                apk = dist / "AdisDB-android.apk"
                if android_state != "absent":
                    payload = b"previously published APK"
                    mobile.write_text(json.dumps({"version": ANDROID,
                                                 "sha256": hashlib.sha256(payload).hexdigest()}), encoding="utf-8")
                    if android_state != "incomplete":
                        apk.write_bytes(payload if android_state == "valid" else b"corrupted APK")
                before = {file: file.read_bytes() for file in dist.rglob("*") if file.is_file()}

                run = subprocess.run(
                    [PWSH, "-NoProfile", "-File", str(ROOT / "tools/promote-latest-release.ps1"),
                     "-DistRoot", str(dist), "-DesktopVersion", DESKTOP, "-AndroidVersion", ANDROID, "-DesktopOnly"],
                    capture_output=True, encoding="utf-8", timeout=45,
                )
                if android_state in ("incomplete", "corrupt"):
                    self.assertNotEqual(run.returncode, 0)
                    self.assertIn("Android", run.stderr)
                    self.assertEqual({file: file.read_bytes() for file in dist.rglob("*") if file.is_file()}, before)
                    continue

                self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
                self.assertTrue((dist / "installer/AdisDB-setup.exe").is_file())
                for suffix in PLATFORMS.values():
                    self.assertTrue((dist / f"AdisDB-{suffix}").is_file())
                sums = (dist / "SHA256SUMS.txt").read_text(encoding="utf-8").splitlines()
                release = json.loads((dist / "release-manifest.json").read_text(encoding="utf-8"))
                if android_state == "valid":
                    self.assertEqual(mobile.read_bytes(), before[mobile])
                    self.assertEqual(apk.read_bytes(), before[apk])
                    self.assertEqual(release["android"]["version"], ANDROID)
                    self.assertEqual(len(sums), 7)
                else:
                    self.assertNotIn("android", release)
                    self.assertEqual(len(sums), 6)

    def test_default_stable_directory_requires_retained_android(self):
        with tempfile.TemporaryDirectory() as folder:
            workspace = Path(folder)
            dist = workspace / "dist"
            dist.mkdir()
            self.create_desktop_candidate(dist)
            tools = workspace / "tools"
            tools.mkdir()
            script = tools / "promote-latest-release.ps1"
            shutil.copyfile(ROOT / "tools/promote-latest-release.ps1", script)
            before = {file: file.read_bytes() for file in dist.rglob("*") if file.is_file()}
            run = subprocess.run(
                [PWSH, "-NoProfile", "-File", str(script), "-DesktopVersion", DESKTOP,
                 "-AndroidVersion", ANDROID, "-DesktopOnly"],
                capture_output=True, encoding="utf-8", timeout=45,
            )
            self.assertNotEqual(run.returncode, 0)
            self.assertIn("Android", run.stderr)
            self.assertEqual({file: file.read_bytes() for file in dist.rglob("*") if file.is_file()}, before)

    def create_desktop_candidate(self, dist):
        assets = {}
        for platform, suffix in PLATFORMS.items():
            name = f"AdisDB-{DESKTOP}-{suffix}"
            payload = platform.encode()
            (dist / name).write_bytes(payload)
            assets[platform] = {
                "downloadUrl": f"https://example.invalid/dist/{name}",
                "sha256": hashlib.sha256(payload).hexdigest(),
                "sizeBytes": len(payload),
            }
        (dist / "installer").mkdir()
        installer = f"AdisDB-{DESKTOP}.exe"
        payload = b"Windows installer"
        (dist / "installer" / installer).write_bytes(payload)
        windows = assets["windows-x64"]
        update = {"version": DESKTOP, "channel": "STABLE", **windows, "platforms": assets}
        release = {
            "version": DESKTOP,
            "portable": {
                "file": f"AdisDB-{DESKTOP}-win64.zip",
                "url": windows["downloadUrl"],
                "sha256": windows["sha256"],
            },
            "installer": {
                "file": installer,
                "url": f"https://example.invalid/dist/installer/{installer}",
                "sha256": hashlib.sha256(payload).hexdigest(),
            },
            "android": {"version": "older"},
        }
        for name, content in (("update-manifest.json", update), ("release-manifest.json", release)):
            (dist / name).write_text(json.dumps(content), encoding="utf-8")
