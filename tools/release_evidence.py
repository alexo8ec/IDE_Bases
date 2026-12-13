"""Bind native desktop checks to the revision, updater manifest and packaged binaries."""

import argparse
import hashlib
import json
import re
from pathlib import Path
from urllib.parse import urlparse


RUNTIMES = {
    "windows-x64": "host-jdk",
    "linux-x64": "bundled",
    "linux-arm64": "bundled",
    "macos-arm64": "bundled",
    "macos-x64": "bundled",
}
CHECKS = ["bundled-launch", "packaged-application-graphics"]


def digest(path):
    with path.open("rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()


def evidence_release(dist, revision):
    if not re.fullmatch(r"[a-f0-9]{40}", revision or ""):
        raise ValueError("Se requiere el SHA completo de la revisión probada.")
    manifest_path = dist / "update-manifest.json"
    manifest = json.loads(manifest_path.read_text(encoding="utf-8-sig"))
    publication = json.loads((dist / "publication-report.json").read_text(encoding="utf-8-sig"))
    version, channel, jar = manifest["version"], manifest["channel"], publication["applicationJarSha256"]
    if (version != publication.get("desktopVersion") or channel != publication.get("channel")
            or channel not in {"STABLE", "BETA", "NIGHTLY"} or not isinstance(jar, str)
            or not re.fullmatch(r"[a-f0-9]{64}", jar)):
        raise ValueError("El manifiesto y el informe del candidato no coinciden.")
    canonical_manifest = json.dumps(manifest, sort_keys=True, separators=(",", ":")).encode("utf-8")
    return {
        "revision": revision, "version": version, "channel": channel,
        "manifestCanonicalSha256": hashlib.sha256(canonical_manifest).hexdigest(), "applicationJarSha256": jar,
    }, manifest["platforms"]


def package_evidence(platform, asset):
    return {
        "platform": platform, "package": Path(urlparse(asset["downloadUrl"]).path).name,
        "packageSha256": asset["sha256"], "packageBytes": asset["sizeBytes"],
        "graphicalRuntime": RUNTIMES[platform], "passedChecks": CHECKS,
    }


def verify(dist, receipt_dir, revision):
    release, platforms = evidence_release(dist, revision)
    receipts = list(receipt_dir.glob("*.json"))
    expected_names = {f"{platform}.json" for platform in RUNTIMES}
    if {path.name for path in receipts} != expected_names:
        raise ValueError("Se requieren los cinco recibos de escritorio de la misma ejecución.")
    verified = []
    for path in sorted(receipts):
        platform = path.stem
        expected = package_evidence(platform, platforms[platform])
        receipt = json.loads(path.read_text(encoding="utf-8"))
        if receipt != (release | expected):
            raise ValueError(f"{platform}: el recibo no coincide con la revisión, el paquete o el JAR.")
        package = dist / expected["package"]
        if package.stat().st_size != expected["packageBytes"] or digest(package) != expected["packageSha256"]:
            raise ValueError(f"{platform}: cambió el paquete después de la prueba.")
        verified.append(expected)
    return release | {"platforms": verified}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dist-root", type=Path, required=True)
    parser.add_argument("--receipt-dir", type=Path, required=True)
    parser.add_argument("--revision", required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    proof = verify(args.dist_root, args.receipt_dir, args.revision)
    args.output.write_text(json.dumps(proof, indent=2) + "\n", encoding="utf-8")
    print(f"{proof['version']} {proof['channel']}: five native receipts verified")


if __name__ == "__main__":
    main()
