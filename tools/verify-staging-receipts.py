"""Check the exported receipts and audit trail of an AdisDB staging rehearsal."""

import argparse
import json
import runpy
from pathlib import Path


CASES = {
    "reviewed": ("REVISADA", True, 0),
    "changed-artifact": ("ARTEFACTO_RECHAZADO", False, 1),
    "changed-target": ("REVISION_DESTINO", False, 1),
    "applied": ("CORRECTA", True, 0),
    "replay": ("CORRECTA", True, 0),
    "missing-audit": ("SIN_AUDITORIA", False, 0),
}


def require(condition, description):
    if not condition:
        raise ValueError(description)


def count_is(report, field, expected):
    value = report.get(field)
    return type(value) is int and value == expected


def verify(root, revision):
    helpers = runpy.run_path(str(Path(__file__).with_name("run-migration-promotion.py")))
    hex_string = helpers["hex_string"]
    audit_matches = helpers["audit_matches"]
    require(hex_string(revision, 40), "La revisión esperada debe ser un SHA completo.")
    reports = {}
    for case, (outcome, success, exit_code) in CASES.items():
        directory = root / case
        report = json.loads((directory / "promotion-result.json").read_text(encoding="utf-8"))
        require(isinstance(report, dict), f"{case}: recibo inválido.")
        require(report.get("revision") == revision and report.get("environment") == "staging"
                and report.get("engine") == "POSTGRESQL", f"{case}: revisión, ambiente o motor distinto.")
        require(report.get("outcome") == outcome and report.get("success") is success
                and count_is(report, "cliExitCode", exit_code),
                f"{case}: resultado inesperado.")
        require(all(hex_string(report.get(key), size) for key, size in (
            ("jarSha256", 64), ("targetFingerprint", 16), ("attemptFingerprint", 16), ("targetReview", 64),
        )), f"{case}: huellas inválidas.")
        audit = directory / "audit-log.properties"
        if case == "missing-audit":
            require(not audit.exists() and report.get("cliOutcome") == "CORRECTA",
                    f"{case}: el caso de auditoría ausente no corresponde al resultado de la CLI.")
        else:
            require(audit_matches(audit, report), f"{case}: la auditoría no corresponde al recibo.")
        reports[case] = report

    for key in ("jarSha256", "targetFingerprint"):
        require(len({report[key] for report in reports.values()}) == 1, f"Los recibos no comparten {key}.")
    require(len({report["attemptFingerprint"] for report in reports.values()}) == len(CASES),
            "Hay intentos duplicados entre los casos.")

    reviewed = reports["reviewed"]
    applied = reports["applied"]
    require(count_is(reviewed, "pending", 1) and count_is(applied, "applied", 1) and applied.get("versions") == ["1"],
            "La revisión y la primera promoción deben corresponder a una migración.")
    require(reviewed["targetReview"] != applied["targetReview"], "Falta una revisión nueva tras el cambio de esquema.")
    for case in ("changed-artifact", "changed-target"):
        require(reports[case]["targetReview"] == reviewed["targetReview"], f"{case}: no se usó la revisión anterior.")
    for case in ("replay", "missing-audit"):
        report = reports[case]
        require(report["targetReview"] == applied["targetReview"] and count_is(report, "applied", 0)
                and report.get("versions") == [], f"{case}: el reintento cambió el plan o volvió a escribir.")

    approvals = applied.get("approvals")
    require(isinstance(approvals, list) and len(approvals) == 1 and isinstance(approvals[0], dict),
            "Falta la aprobación de la migración aplicada.")
    approval = approvals[0]
    require(approval.get("version") == "1" and hex_string(approval.get("artifactHash"), 64)
            and hex_string(approval.get("approvalHash"), 64), "Las huellas de aprobación son inválidas.")
    require(reports["changed-artifact"].get("approvals") == [], "El artefacto editado figura como aprobado.")
    for case in CASES.keys() - {"changed-artifact"}:
        require(reports[case].get("approvals") == approvals, f"{case}: el artefacto aprobado cambió.")
    return applied["jarSha256"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--receipts", required=True, type=Path)
    parser.add_argument("--revision", required=True)
    args = parser.parse_args()
    try:
        digest = verify(args.receipts, args.revision)
    except (OSError, ValueError) as error:
        parser.exit(1, f"Fallo de verificación del ensayo. {error}\n")
    print(f"{len(CASES)} recibos verificados para la revisión {args.revision}. SHA-256 del JAR {digest}.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
