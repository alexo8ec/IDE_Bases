"""Run desktop scenarios on a fresh Windows MariaDB or MySQL instance."""
import argparse
from contextlib import nullcontext
import os
from pathlib import Path
import runpy
import secrets
import shutil
import socket
import subprocess
import sys
import tempfile
import time

ROOT = Path(__file__).resolve().parent.parent
WINDOWLESS = getattr(subprocess, "CREATE_NO_WINDOW", 0)
SCENARIOS = {
    "toolbar": "QueryEngineToolbarWindowTest",
    "structure": "MigrationSandboxServiceTest",
    "editor": "NativeMariaDbEditorCancellationTest",
    "diagram": "NativeMariaDbCatalogRelationshipTest",
    "sync": "NativeMysqlRowSynchronizationTest",
    "sync-cli": "NativeMysqlComparisonCliTest",
    "backup-tasks": "NativeMysqlBackupTasksTest",
    "cross-sync": "NativeCrossEngineComparisonTest",
    "routine": "NativeMysqlRoutineSignatureTest",
    "columns": "NativeMysqlColumnCatalogTest",
    "migration-grants": "NativeMysqlScheduledGrantsTest",
    "performance": "NativeMysqlWorkbenchFlowsTest",
    "maintenance": "NativeMysqlMaintenanceTest",
    "crash": "SandboxProvidersTest",
    "promotion": "NativeMysqlFamilyPromotionTest",
    "paging": "NativeQueryStreamingTest",
    "performance-baseline": "NativePerformanceBaseline",
    "performance-cancel": "NativePerformanceBaseline",
    "performance-catalog": "NativePerformanceBaseline",
}

SYNC_SUPPORT = ["SandboxProvidersTest.java", "NativeCheckpointLoadTest.java", "NativePostgresDiagramForeignKeysTest.java"]

def backup_accounts(engine, secrets_by_role):
    statements = []
    roles = (
        ("reader", "SELECT, SHOW VIEW", "adisdb_sync"),
        ("writer", "SELECT, INSERT, CREATE, DROP, REFERENCES, CREATE VIEW, SHOW VIEW", "adisdb_sync_restore"),
    )
    for name, grants, database in roles:
        user = f"'adisdb_backup_{name}'@'127.0.0.1'"
        role = f"adisdb_backup_{name}_role"
        keyword = "TO" if engine == "mysql" else "FOR"
        statements.extend([
            f"CREATE USER {user} IDENTIFIED BY '{secrets_by_role[name]}';\n",
            f"CREATE ROLE {role};\n",
            f"GRANT {grants} ON {database}.* TO {role};\n",
            f"GRANT {role} TO {user};\n",
            f"SET DEFAULT ROLE {role} {keyword} {user};\n",
        ])
    return "".join(statements)


def performance_account(password):
    if not password:
        return ""
    return (f"CREATE USER 'adisdb_bench'@'127.0.0.1' IDENTIFIED BY '{password}';\n"
            "GRANT SELECT, INSERT ON adisdb_sync.* TO 'adisdb_bench'@'127.0.0.1';\n")


def promotion_accounts(secret, authority):
    if not secret:
        return ""
    writer = "'adisdb_stage_writer'@'127.0.0.1'"
    statements = [f"CREATE USER {writer} IDENTIFIED BY '{secret}';\n"]
    for suffix in ("denied", "partial", "approved", "cli", "cli_approved", "approval"):
        database = f"adisdb_stage_{suffix}"
        statements.append(f"CREATE DATABASE {database};\n")
        if suffix != "approval":
            statements.append(f"GRANT CREATE, SELECT, INSERT ON {database}.* TO {writer};\n")
        elif authority:
            statements.append(f"GRANT ALL ON {database}.* TO {authority};\n")
        if suffix in ("cli", "cli_approved", "approval"):
            allowed = "FALSE" if suffix == "cli" else "TRUE"
            statements.append(f"CREATE TABLE {database}.environment_marker(allowed BOOLEAN NOT NULL);\n"
                              f"INSERT INTO {database}.environment_marker VALUES({allowed});\n")
    return "".join(statements)


def server_commands(bin_dir, folder, data, port, password, engine, backup_secrets, performance, checkpoint=False,
                    promotion_secret=None, performance_secret=None, toolbar=False, columns=False, migration_grants=False,
                    partial_revokes=False):
    init = folder / "init.sql"
    backup_sql = backup_accounts(engine, backup_secrets) if backup_secrets else ""
    if engine == "mysql":
        account = "'adisdb_fixture'@'127.0.0.1'"
        toolbar_sql = ("CREATE DATABASE adisdb_lab;\n"
                       "CREATE TABLE adisdb_lab.qa_toolbar_columns (persisted_only int);\n"
                       f"CREATE USER 'adisdb_lab'@'127.0.0.1' IDENTIFIED BY '{password}';\n"
                       "GRANT SELECT, CREATE TEMPORARY TABLES ON adisdb_lab.* TO 'adisdb_lab'@'127.0.0.1';\n") if toolbar else ""
        metrics = f"GRANT SELECT ON performance_schema.events_statements_summary_by_digest TO {account};\n" if performance else ""
        checkpoint_grants = (f"GRANT CREATE USER ON *.* TO {account};\n"
                             f"GRANT ALL ON adisdb_crash_qa.* TO {account} WITH GRANT OPTION;\n") if checkpoint else ""
        migration_sql = migration_grant_accounts(password, engine, account, partial_revokes) if migration_grants else ""
        init.write_text(f"CREATE USER {account} IDENTIFIED BY '{password}';\n"
                        "CREATE ROLE adisdb_sync_review_role;\n"
                        f"GRANT adisdb_sync_review_role TO {account};\n"
                        f"GRANT ALL ON adisdb_sync.* TO {account};\n"
                        f"GRANT ALL ON adisdb_sync_restore.* TO {account};\n"
                        f"GRANT SHUTDOWN ON *.* TO {account};\n" + backup_sql + metrics + checkpoint_grants
                        + promotion_accounts(promotion_secret, account) + performance_account(performance_secret)
                        + toolbar_sql + (column_catalog_accounts(password, account) if columns else "") + migration_sql,
                        encoding="ascii")
        base = [bin_dir / "mysqld.exe", "--no-defaults", f"--basedir={bin_dir.parent}",
                f"--datadir={data}", f"--log-error={folder / 'server.log'}"]
        return (base + ["--initialize-insecure"],
                base + ["--no-monitor", "--skip-name-resolve", "--mysqlx=OFF",
                        "--bind-address=127.0.0.1", f"--port={port}", "--skip-log-bin", f"--init-file={init}", f"--tmpdir={folder}"]
                + (["--partial-revokes=ON"] if partial_revokes else []),
                "adisdb_fixture", "ssl-mode=REQUIRED\n")
    start = [bin_dir / "mysqld.exe", f"--defaults-file={data / 'my.ini'}", f"--basedir={bin_dir.parent}",
             f"--datadir={data}", "--innodb-use-native-aio=0", "--bind-address=127.0.0.1", f"--port={port}",
             f"--log-error={folder / 'server.log'}", f"--tmpdir={folder}"]
    if promotion_secret:
        init.write_text(promotion_accounts(promotion_secret, None), encoding="ascii")
        start.append(f"--init-file={init}")
    return ([bin_dir / "mysql_install_db.exe", f"--datadir={data}", f"--port={port}", f"--password={password}"],
            start,
            "root", "")


def column_catalog_accounts(password, authority):
    reader = "'adisdb_column_reader'@'127.0.0.1'"
    scope = "adisdb_column_qa"
    alternate = "adisdb_column_alt"
    statements = [
        f"CREATE DATABASE {scope}", f"CREATE DATABASE {alternate}",
        f"CREATE TABLE {scope}.people (visible int, private_col int, write_only int)",
        f"CREATE TABLE {alternate}.people (other_value int)",
        f"CREATE TABLE {scope}.`odd``table` (`item.value` int)",
        f"CREATE USER {reader} IDENTIFIED BY '{password}'",
        "CREATE ROLE adisdb_column_extra",
        f"GRANT SELECT (visible), INSERT (write_only), UPDATE (write_only) ON {scope}.people TO {reader}",
        f"GRANT SELECT ON {scope}.`odd``table` TO {reader}",
        f"GRANT SELECT ON {alternate}.people TO {reader}",
        f"GRANT CREATE TEMPORARY TABLES ON {scope}.* TO {reader}",
        f"GRANT SELECT (private_col) ON {scope}.people TO adisdb_column_extra",
        f"GRANT adisdb_column_extra TO {reader}",
    ]
    if authority:
        statements += [f"GRANT ALL ON {database}.* TO {authority}" for database in (scope, alternate)]
    return "".join(statement + ";\n" for statement in statements)


def migration_grant_accounts(password, engine, authority, partial_revokes=False):
    databases = ("adisdb_grant_source", "adisdb_grant_target", "adisdb_grant_create", "adisdb_grant_objects")
    statements = [f"CREATE DATABASE {name}" for name in databases]
    for user in ("adisdb_grant_reader", "adisdb_grant_writer", "adisdb_grant_runner", "adisdb_grant_creator"):
        statements.append(f"CREATE USER '{user}'@'127.0.0.1' IDENTIFIED BY '{password}'")
    role = "adisdb_grant_key_writer"
    writer = "'adisdb_grant_writer'@'127.0.0.1'"
    keyword = "TO" if engine == "mysql" else "FOR"
    statements += [f"CREATE ROLE {role}", f"GRANT {role} TO {writer}", f"SET DEFAULT ROLE {role} {keyword} {writer}"]
    creator = "'adisdb_grant_creator'@'127.0.0.1'"
    statements += ["CREATE ROLE adisdb_grant_ddl_active", "CREATE ROLE adisdb_grant_ddl_index", "CREATE ROLE adisdb_grant_ddl_inactive",
                   "GRANT adisdb_grant_ddl_index TO adisdb_grant_ddl_active",
                   f"GRANT adisdb_grant_ddl_active TO {creator}", f"GRANT adisdb_grant_ddl_inactive TO {creator}",
                   f"SET DEFAULT ROLE adisdb_grant_ddl_active {keyword} {creator}"]
    if authority:
        statements += [f"GRANT ALL ON {name}.* TO {authority} WITH GRANT OPTION" for name in databases]
    if engine == "mysql":
        restricted = "'adisdb_grant_restricted'@'127.0.0.1'"
        statements += [f"CREATE USER {restricted} IDENTIFIED BY '{password}'", "CREATE DATABASE adisdb_grant_pattern"]
        statements.append(f"GRANT SELECT ON adisdb_grant_pattern.* TO {authority}")
        if partial_revokes:
            statements += [f"GRANT CREATE, INSERT ON *.* TO {restricted}",
                           f"REVOKE CREATE ON adisdb_grant_pattern.* FROM {restricted}"]
        else:
            statements += [f"GRANT CREATE ON `adisdb_grant_patter_`.* TO {restricted}",
                           f"GRANT INSERT ON `adisdb_grant_patter%`.* TO {restricted}"]
    return "".join(statement + ";\n" for statement in statements)


def exercise(bin_dir, app, driver, test, libraries, scenario, engine="mariadb", sqlite_driver=None, h2_driver=None,
             cut_network=False, openssl="openssl", checkpoint_rows=301, checkpoint_batch=1, checkpoint_point="after",
             require_grouped=False, mysql_rewrite_batches=False, require_compact=False, concurrent_stress=False,
             reference=None, partial_revokes=False):
    java_compiler = Path(shutil.which("javac")).resolve()
    password = secrets.token_hex(24)
    promotion_secret = secrets.token_hex(24) if scenario == "promotion" else None
    performance_secret = secrets.token_hex(24) if scenario in {
        "performance-baseline", "performance-cancel", "performance-catalog"
    } else None
    backup_secrets = {role: secrets.token_hex(24) for role in ("reader", "writer")} if scenario in {"backup-tasks", "cross-sync", "paging"} else {}

    def redact(text):
        for secret in (password, promotion_secret, performance_secret, *backup_secrets.values()):
            if secret:
                text = text.replace(secret, "[REDACTED]")
        return text

    prefix = "adisdb-mysql-qa-" if scenario == "toolbar" and engine == "mysql" else "adisdb-maria-editor-"
    with tempfile.TemporaryDirectory(prefix=prefix) as tmp:
        folder = Path(tmp)
        data = folder / "data"
        classes = folder / "classes"
        classes.mkdir()
        cp = os.pathsep.join(map(str, (classes, app, libraries / "*")))
        sources = [test]
        if scenario in {"sync", "crash"}:
            sources += [ROOT / "tests" / "com" / "nexodb" / "db" / name for name in SYNC_SUPPORT]
            sources = list(dict.fromkeys(sources))
        if scenario == "sync-cli":
            sources.append(test.with_name("ComparisonAndSymbolsTest.java"))
        if scenario == "toolbar":
            sources.append(ROOT / "tests/com/nexodb/db/ComparisonAndSymbolsTest.java")
        if scenario == "structure":
            sources.append(ROOT / "tests/com/nexodb/MetadataFixture.java")
        subprocess.run([java_compiler, "--release", "17", "-encoding", "UTF-8", "-cp", cp,
                        "-d", classes, *sources], check=True, timeout=60)
        with socket.socket() as reserve:
            reserve.bind(("127.0.0.1", 0))
            port = reserve.getsockname()[1]
        initialize, start, user, tls = server_commands(bin_dir, folder, data, port, password, engine,
                                                       backup_secrets, scenario == "performance", scenario == "crash",
                                                       promotion_secret, performance_secret, toolbar=scenario == "toolbar",
                                                       columns=scenario == "columns", migration_grants=scenario == "migration-grants",
                                                       partial_revokes=partial_revokes)
        if promotion_secret:
            certificate = folder / "staging-cert.pem"
            key = folder / "staging-key.pem"
            subprocess.run([openssl, "req", "-x509", "-nodes", "-newkey", "rsa:2048", "-days", "2",
                            "-subj", "/CN=localhost", "-addext", "subjectAltName=IP:127.0.0.1",
                            "-keyout", key, "-out", certificate], check=True, capture_output=True, timeout=25,
                           creationflags=WINDOWLESS)
            subprocess.run([java_compiler.with_name("keytool.exe"), "-importcert", "-noprompt", "-alias", "fixture",
                            "-file", certificate, "-keystore", folder / "staging-trust.p12", "-storetype", "PKCS12",
                            "-storepass", "fixture-truststore"], check=True, capture_output=True, timeout=25,
                           creationflags=WINDOWLESS)
            if engine == "mariadb":
                subprocess.run([openssl, "req", "-x509", "-nodes", "-newkey", "rsa:2048", "-days", "2",
                                "-subj", "/CN=other-authority", "-keyout", folder / "other-key.pem",
                                "-out", folder / "other-cert.pem"], check=True, capture_output=True, timeout=25,
                               creationflags=WINDOWLESS)
            start.extend((f"--ssl-ca={certificate}", f"--ssl-cert={certificate}", f"--ssl-key={key}"))
        if scenario == "performance":
            start.append("--performance-schema=ON")
        bootstrap = subprocess.run(initialize, capture_output=True, timeout=90, creationflags=WINDOWLESS)
        if bootstrap.returncode:
            raise RuntimeError(redact(bootstrap.stderr.decode(errors="replace")))
        client = folder / "fixture-client.ini"
        client.write_text(f"[client]\nuser={user}\npassword={password}\nhost=127.0.0.1\nport={port}\nprotocol=TCP\n{tls}",
                          encoding="ascii")
        log_path = folder / "server.log"
        admin = [bin_dir / "mysqladmin.exe", f"--defaults-file={client}"]
        if engine == "mysql":
            admin.append("--no-login-paths")
        server = subprocess.Popen(start, creationflags=WINDOWLESS)
        try:
            deadline = time.monotonic() + 25
            while time.monotonic() < deadline:
                if server.poll() is not None:
                    raise RuntimeError("The disposable MariaDB process stopped early")
                try:
                    if subprocess.run(admin + ["status"], capture_output=True, timeout=3,
                                      creationflags=WINDOWLESS).returncode == 0:
                        break
                except subprocess.TimeoutExpired:
                    pass
                time.sleep(0.2)
            else:
                raise TimeoutError("The disposable MariaDB process did not start")
            if engine == "mariadb" and (backup_secrets or performance_secret or scenario in {"columns", "migration-grants"}):
                mysql = [bin_dir / "mysql.exe", f"--defaults-file={client}", "--batch", "--raw", "--skip-column-names"]
                location = subprocess.check_output(mysql + ["--execute", "SELECT @@datadir"], timeout=15,
                                                   creationflags=WINDOWLESS).decode().strip()
                if not Path(location).samefile(data):
                    raise RuntimeError("Refusing to provision a server outside the fixture")
                account_sql = backup_accounts(engine, backup_secrets) if backup_secrets else ""
                columns_sql = column_catalog_accounts(password, None) if scenario == "columns" else ""
                migration_sql = migration_grant_accounts(password, engine, None) if scenario == "migration-grants" else ""
                seed = subprocess.run(mysql, input=(account_sql + performance_account(performance_secret)
                                                    + columns_sql + migration_sql).encode("ascii"),
                                      capture_output=True, timeout=15, creationflags=WINDOWLESS)
                if seed.returncode:
                    raise RuntimeError(redact(seed.stderr.decode("utf-8", errors="replace")))
            env = dict(os.environ, ADISDB_MARIA_EDITOR_PASSWORD=password, APPDATA=str(folder), LOCALAPPDATA=str(folder))
            env.update({f"ADISDB_NATIVE_BACKUP_{role.upper()}_PASSWORD": secret for role, secret in backup_secrets.items()})
            if promotion_secret:
                env["ADISDB_NATIVE_PROMOTION_PASSWORD"] = promotion_secret
            if performance_secret:
                env["ADISDB_NATIVE_BENCH_PASSWORD"] = performance_secret
            headless = "-Djava.awt.headless=false" if scenario in {"diagram", "toolbar"} else "-Djava.awt.headless=true"
            package = "ui" if scenario in {"editor", "diagram", "toolbar"} else "db"
            options = [f"-Dadisdb.test.sqlite.driver={sqlite_driver}"] if sqlite_driver else []
            if scenario == "paging":
                options.append("-Xmx96m")
            if scenario in {"backup-tasks", "performance"} and h2_driver:
                options.append(f"-Dadisdb.test.h2.driver={h2_driver}")
            test_args = [str(port), folder, driver, engine]
            if scenario == "structure":
                test_args = ["--structure", engine.upper(), str(port), folder]
            if scenario == "toolbar":
                options.append("-Dflatlaf.uiScale=2")
                test_args = [str(port), folder, driver]
                if engine == "mysql":
                    env["ADISDB_QA_MYSQL_PASSWORD"] = password
                    test_args = ["mysql", str(port), "", driver, folder]
            if performance_secret:
                options.append("-Xmx256m")
                test_args.append(sqlite_driver or "-")
                if scenario == "performance-cancel":
                    test_args.append("cancel")
            if scenario == "crash":
                test_args = [f"--{engine}-crash-fixture", str(port), folder, driver, folder / "crash-result"]
                options.extend([f"-Dadisdb.test.checkpoint.rows={checkpoint_rows}",
                                f"-Dadisdb.test.checkpoint.batch={checkpoint_batch}",
                                f"-Dadisdb.test.checkpoint.requireGrouped={str(require_grouped).lower()}",
                                f"-Dadisdb.test.checkpoint.requireCompact={str(require_compact).lower()}",
                                f"-Dadisdb.test.checkpoint.concurrentStress={str(concurrent_stress).lower()}",
                                f"-Dadisdb.test.checkpoint.mysqlRewrite={str(mysql_rewrite_batches).lower()}"])
                if checkpoint_point == "before":
                    options.append("-Dadisdb.test.checkpoint.beforeCommit=true")
                elif checkpoint_point == "written":
                    options.append("-Dadisdb.test.checkpoint.batchWritten=true")
            route = (runpy.run_path(str(ROOT / "tools/checkpoint-delay-relay.py"))["interrupted_route"](port, folder)
                     if cut_network else nullcontext((None, None)))
            with route as (relay_port, _):
                if relay_port:
                    options.append(f"-Dadisdb.test.checkpoint.relayPort={relay_port}")
                attempts = [(None, app, None)]
                if reference:
                    attempts = [("candidate", app, "catalog-seed"), ("reference", reference, "catalog-read"),
                                ("reference", reference, "catalog-read"), ("candidate", app, "catalog-read")]
                for label, jar, mode in attempts:
                    classpath = os.pathsep.join(map(str, (classes, jar, libraries / "*")))
                    if scenario == "structure":
                        classpath += os.pathsep + str(driver)
                    arguments = test_args if mode is None else [*test_args, mode]
                    if label:
                        print(f"Catalog repeat: {label} {mode}", flush=True)
                    try:
                        attempt = subprocess.run(
                            [java_compiler.with_name("java.exe"), "-Dfile.encoding=UTF-8", headless, *options,
                             "-Dflatlaf.uiScale=2", "-Dnexodb.disableDraftPersistence=true", "-cp", classpath,
                             f"com.nexodb.{package}." + SCENARIOS[scenario], *arguments], capture_output=True,
                            timeout=900 if scenario == "performance-baseline" else
                            480 if scenario in {"crash", "performance-catalog"} else
                            170 if scenario in {"sync", "sync-cli", "backup-tasks", "cross-sync"} else 75,
                            cwd=folder, env=env, creationflags=WINDOWLESS)
                    except subprocess.TimeoutExpired as error:
                        if error.stdout:
                            print(redact(error.stdout.decode("utf-8", errors="replace")), end="")
                        if error.stderr:
                            print(redact(error.stderr.decode("utf-8", errors="replace")), file=sys.stderr)
                        raise TimeoutError("The isolated database scenario did not finish in time") from None
                    print(redact(attempt.stdout.decode("utf-8", errors="replace")), end="", flush=True)
                    if attempt.returncode:
                        raise RuntimeError(redact(attempt.stderr.decode("utf-8", errors="replace")))
        except Exception:
            if log_path.is_file():
                print(redact(log_path.read_text(encoding="utf-8", errors="replace"))[-2000:], file=sys.stderr)
            raise
        finally:
            if server.poll() is None:
                try:
                    shutdown = subprocess.run(admin + ["shutdown"],
                                              capture_output=True, timeout=15, creationflags=WINDOWLESS)
                    if not shutdown.returncode:
                        server.wait(25)
                    else:
                        print("Fixture shutdown: " + shutdown.stderr.decode(errors="replace")
                              .replace(password, "[REDACTED]").strip())
                except subprocess.TimeoutExpired:
                    print("Fixture shutdown exceeded the drain interval.")
                finally:
                    if server.poll() is None:
                        server.terminate()
                        server.wait(10)

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--server-bin", type=Path, required=True)
    parser.add_argument("--jdbc-driver", type=Path, required=True)
    parser.add_argument("--sqlite-driver", type=Path, help="Pinned SQLite JDBC driver for the commit recovery fixture")
    parser.add_argument("--cut-network", action="store_true", help="Drop the reply to COMMIT in the local recovery fixture")
    parser.add_argument("--checkpoint-rows", type=int, default=301, help="Synthetic rows per table")
    parser.add_argument("--checkpoint-batch", type=int, default=1, help="Batch at which the writer is interrupted")
    parser.add_argument("--checkpoint-point", choices=("written", "before", "after"), default="after")
    parser.add_argument("--require-grouped", action="store_true", help="Fail if the crash recovery uses individual key lookups")
    parser.add_argument("--require-compact", action="store_true", help="Require multi-row INSERTs when recovering the fixture")
    parser.add_argument("--concurrent-stress", action="store_true", help="Block and cancel two retries while reading the catalog")
    parser.add_argument("--mysql-rewrite-batches", action="store_true", help="Exercise Connector/J batch rewriting for the restricted fixture writer")
    parser.add_argument("--openssl", default="openssl", help="OpenSSL executable for the disposable staging certificate")
    parser.add_argument("--h2-driver", type=Path, help="Pinned H2 JDBC driver for the transfer fixture")
    parser.add_argument("--jar", type=Path, default=ROOT / "build" / "nexodb-studio.jar")
    parser.add_argument("--reference-jar", type=Path, help="Second JAR for the paired catalog measurement")
    parser.add_argument("--libraries", type=Path, default=ROOT / "build" / "lib")
    parser.add_argument("--test-source", type=Path)
    parser.add_argument("--scenario", choices=SCENARIOS, default="editor")
    parser.add_argument("--engine", choices=("mariadb", "mysql"), default="mariadb")
    parser.add_argument("--partial-revokes", action="store_true", help="Enable MySQL partial revokes for migration-grants")
    args = parser.parse_args()
    if os.name != "nt" or not shutil.which("javac"):
        parser.error("Windows database binaries and the Java compiler are required")
    if args.engine == "mysql" and args.scenario in {"editor", "diagram"}:
        parser.error("The desktop editor and diagram fixtures require MariaDB")
    if args.partial_revokes and (args.engine != "mysql" or args.scenario != "migration-grants"):
        parser.error("--partial-revokes requires the MySQL migration-grants fixture")
    if args.scenario == "performance" and not args.h2_driver:
        parser.error("The performance and structure scenario requires --h2-driver for the cross-engine copy")
    if args.scenario == "crash" and not args.sqlite_driver:
        parser.error("The crash recovery scenario requires --sqlite-driver")
    if args.scenario in {"performance-baseline", "performance-cancel"} and not args.sqlite_driver:
        parser.error("--sqlite-driver is required for the performance fixture")
    if bool(args.reference_jar) != (args.scenario == "performance-catalog"):
        parser.error("--reference-jar is required for, and only used by, performance-catalog")
    if args.cut_network and args.scenario != "crash":
        parser.error("--cut-network requires --scenario crash")
    if args.require_compact and args.scenario != "crash":
        parser.error("--require-compact requires --scenario crash")
    if args.concurrent_stress and not args.cut_network:
        parser.error("--concurrent-stress requires --cut-network")
    if args.scenario != "crash" and (args.checkpoint_rows, args.checkpoint_batch, args.checkpoint_point, args.require_grouped) != (301, 1, "after", False):
        parser.error("Checkpoint options require --scenario crash")
    if not 301 <= args.checkpoint_rows <= 50_000 or not 1 <= args.checkpoint_batch <= args.checkpoint_rows // 250:
        parser.error("Expected 301–50,000 rows and an interruption within a complete batch")
    if args.cut_network and args.checkpoint_point != "after":
        parser.error("--cut-network drops a COMMIT reply and requires --checkpoint-point after")
    if args.mysql_rewrite_batches and (args.engine != "mysql" or args.scenario != "crash"):
        parser.error("--mysql-rewrite-batches requires --engine mysql --scenario crash")
    package = "ui" if args.scenario in {"editor", "diagram", "toolbar"} else "db"
    source = args.test_source or ROOT / "tests" / "com" / "nexodb" / package / (SCENARIOS[args.scenario] + ".java")
    exercise(args.server_bin.resolve(strict=True), args.jar.resolve(strict=True), args.jdbc_driver.resolve(strict=True),
             source.resolve(strict=True), args.libraries.resolve(strict=True), args.scenario, args.engine,
             args.sqlite_driver.resolve(strict=True) if args.sqlite_driver else None,
             args.h2_driver.resolve(strict=True) if args.h2_driver else None, args.cut_network, args.openssl,
             args.checkpoint_rows, args.checkpoint_batch, args.checkpoint_point, args.require_grouped, args.mysql_rewrite_batches,
             args.require_compact, args.concurrent_stress,
             args.reference_jar.resolve(strict=True) if args.reference_jar else None, args.partial_revokes)
