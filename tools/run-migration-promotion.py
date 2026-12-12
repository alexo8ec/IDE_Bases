"""Run the packaged migration CLI and retain a credential-free CI receipt."""

import argparse
import hashlib
import json
import os
import re
import secrets
import shutil
import subprocess
import tempfile
from pathlib import Path


OUTCOMES = {"CORRECTA", "REVISADA", "REVISION_DESTINO", "ARTEFACTO_RECHAZADO", "CONFIGURACION_RECHAZADA", "ERROR",
            "RESULTADO_PARCIAL", "RESULTADO_INCIERTO"}
VERSION = re.compile(r"[0-9][0-9A-Za-z._-]*")


def hex_string(value, length):
    return isinstance(value, str) and re.fullmatch("[0-9a-f]{" + str(length) + "}", value)


def read_cli_receipt(output):
    for line in reversed(output.splitlines()):
        if not line.startswith("{"):
            continue
        try:
            document = json.loads(line)
        except json.JSONDecodeError:
            continue
        if isinstance(document, dict) and isinstance(document.get("success"), bool):
            return document
    return {}


def verified_fields(document, report, exit_code, review_only):
    outcome = document.get("outcome")
    attempt = document.get("attemptFingerprint")
    if not isinstance(outcome, str) or outcome not in OUTCOMES or not hex_string(attempt, 16):
        return {}
    if any(document.get(key) != report[key] for key in ("engine", "environment", "targetFingerprint", "targetReview")):
        return {}
    success_outcome = "REVISADA" if review_only else "CORRECTA"
    if document.get("success") != (exit_code == 0) or (outcome in {"REVISADA", "CORRECTA"}) != (exit_code == 0):
        return {}
    if exit_code == 0 and outcome != success_outcome:
        return {}
    approvals = document.get("approvals", [])
    if not isinstance(approvals, list) or any(
        not isinstance(item, dict) or not isinstance(item.get("version"), str)
        or not VERSION.fullmatch(item["version"]) or not hex_string(item.get("artifactHash"), 64)
        or not hex_string(item.get("approvalHash"), 64) for item in approvals
    ):
        return {}
    fields = {"outcome": outcome, "attemptFingerprint": attempt,
              "approvals": [{key: item[key] for key in ("version", "artifactHash", "approvalHash")} for item in approvals]}
    if exit_code == 0 and review_only:
        pending = document.get("pending")
        fingerprint = document.get("review")
        if type(pending) is not int or not 0 <= pending <= len(approvals) or not hex_string(fingerprint, 64):
            return {}
        fields.update(pending=pending, targetReview=fingerprint)
    elif exit_code == 0:
        applied = document.get("applied")
        versions = document.get("versions")
        if type(applied) is not int or not isinstance(versions, list) or applied != len(versions) or not approvals:
            return {}
        approved_versions = {item["version"] for item in approvals}
        if any(not isinstance(version, str) or version not in approved_versions for version in versions):
            return {}
        fields.update(applied=applied, versions=versions)
    return fields


def write_receipt(path, report):
    temporary = path.with_suffix(".tmp")
    temporary.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    temporary.replace(path)


def audit_matches(path, report):
    try:
        values = dict(line.split("=", 1) for line in path.read_text(encoding="utf-8").splitlines()
                      if line.startswith("entry.") and "=" in line)
    except OSError:
        return False
    for key, value in values.items():
        if not key.endswith(".fingerprint") or value != report["attemptFingerprint"]:
            continue
        row = key.removesuffix("fingerprint")
        if (values.get(row + "action") == "MIGRATION_PROMOTION"
                and values.get(row + "scope") == report["environment"]
                and values.get(row + "connection") == report["targetFingerprint"]
                and values.get(row + "outcome") == report["outcome"]):
            return True
    return False


def tls_options(java, engine, certificate, temporary, env):
    if not certificate:
        return []
    directory = Path(temporary)
    ca = directory / "ca.pem"
    ca.write_text(certificate, encoding="utf-8")
    if engine in {"POSTGRESQL", "MARIADB"}:
        env["ADISDB_PROMOTION_TLS_CA"] = str(ca)
        return []
    executable = shutil.which(java)
    if executable is None:
        raise FileNotFoundError("Java no está disponible.")
    keytool = Path(executable).resolve().with_name("keytool.exe" if os.name == "nt" else "keytool")
    trust_store = directory / "trust.p12"
    password = secrets.token_hex(20)
    subprocess.run([str(keytool), "-importcert", "-noprompt", "-alias", "adisdb-promotion",
                    "-file", str(ca), "-keystore", str(trust_store), "-storetype", "PKCS12",
                    "-storepass:env", "ADISDB_TEMPORARY_STORE_PASSWORD"],
                   env=dict(env, ADISDB_TEMPORARY_STORE_PASSWORD=password),
                   capture_output=True, check=True, timeout=45)
    return ["-Djavax.net.ssl.trustStore=" + str(trust_store), "-Djavax.net.ssl.trustStoreType=PKCS12",
            "-Djavax.net.ssl.trustStorePassword=" + password]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path, required=True)
    parser.add_argument("--migrations", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True, help="New directory for the receipt and local audit log")
    parser.add_argument("--revision", required=True)
    parser.add_argument("--java", default="java")
    parser.add_argument("--review-only", action="store_true", help="Read the target and produce a review receipt without applying")
    args = parser.parse_args()
    engine = os.environ.get("ENGINE", "")
    environment = os.environ.get("SELECTED_ENVIRONMENT", "")
    target = os.environ.get("EXPECTED_TARGET", "")
    review = None if args.review_only else os.environ.get("TARGET_REVIEW", "")
    if (not hex_string(args.revision, 40) or (not args.review_only and not hex_string(review, 64))
            or engine not in {"POSTGRESQL", "MYSQL", "MARIADB", "SQLSERVER"}
            or environment not in {"staging", "produccion"}):
        parser.error("Se requiere una revisión válida, el commit, el motor y el ambiente de promoción.")

    jar = args.jar.resolve(strict=True)
    with jar.open("rb") as stream:
        jar_hash = hashlib.file_digest(stream, "sha256").hexdigest()
    result_dir = args.output.resolve()
    result_dir.mkdir(mode=0o700, parents=True)
    receipt_path = result_dir / "promotion-result.json"
    report = dict(revision=args.revision, jarSha256=jar_hash, engine=engine, environment=environment,
                  targetFingerprint=hashlib.sha256(target.encode("utf-8")).hexdigest()[:16],
                  targetReview=review, outcome="INICIADA", success=False)
    write_receipt(receipt_path, report)

    env = os.environ.copy()
    certificate = env.pop("PROMOTION_CA_PEM", "")
    code = None
    fields = {}
    with tempfile.TemporaryDirectory(prefix="adisdb-promotion-ca-") as temporary:
        try:
            tls = tls_options(args.java, engine, certificate, temporary, env)
            operation = "review-target" if args.review_only else "promote"
            command = [args.java, "-Dfile.encoding=UTF-8", "-Dnexodb.settingsFile=" + str(result_dir / "settings.properties"),
                       *tls, "-jar", str(jar), "--cli", "migration", operation, engine, str(args.migrations),
                       environment, target]
            if not args.review_only:
                command.extend([os.environ.get("CONFIRMATION", ""), review])
            process = subprocess.run(command, env=env, capture_output=True, text=True,
                                     encoding="utf-8", errors="replace", timeout=900)
            code = process.returncode
            document = read_cli_receipt(process.stdout if code == 0 else process.stderr)
            fields = verified_fields(document, report, code, args.review_only)
        except (OSError, subprocess.SubprocessError):
            pass
    report.update(fields or {"outcome": "SIN_RECIBO"})
    report["cliExitCode"] = code
    matched = bool(fields) and audit_matches(result_dir / "audit-log.properties", report)
    if fields and not matched:
        report["cliOutcome"] = report["outcome"]
        report["outcome"] = "SIN_AUDITORIA"
    report["success"] = matched and code == 0
    write_receipt(receipt_path, report)
    print("Resultado de promoción " + report["outcome"])
    return 0 if report["success"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
