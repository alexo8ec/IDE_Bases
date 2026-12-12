"""Run PostgreSQL integration scenarios against a disposable TLS cluster."""
import argparse
from contextlib import nullcontext
import os
import runpy
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import uuid
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WINDOWS = os.name == "nt"
SUFFIX = ".exe" if WINDOWS else ""
NO_WINDOW = subprocess.CREATE_NO_WINDOW if WINDOWS else 0
TESTS = ROOT / "tests" / "com" / "nexodb"
SCENARIOS = {
    "diagram": "ui.NativePostgresVisualToolsWindowTest",
    "guard": "db.NativePostgresDiagramForeignKeysTest",
    "benchmark": "db.NativePostgresReferenceCatalogBench",
    "performance-baseline": "db.NativePerformanceBaseline",
    "routine": "db.NativePostgresRoutineSignatureTest",
    "schema-compare": "ui.NativePostgresSchemaComparisonTest",
    "devops": "ui.NativePostgresDevOpsConcurrencyTest",
    "transfer-cancel": "ui.NativePostgresTransferCancellationTest",
    "backup": "db.NativePostgresBackupRehearsalTest",
    "backup-tasks": "db.NativePortableBackupTasksTest",
    "staging": "db.NativePostgresRestoreTest",
    "paging": "db.NativeQueryStreamingTest",
    "locks": "db.NativePostgresLockMonitorTest",
    "activity": "db.ServerActivityTest",
    "create-database": "db.DatabaseCreationReviewTest",
    "mapped-compare": "db.NativeMappedComparisonTest",
    "administration": "db.NativePostgresAdministrationTest",
    "cross-sync": "db.NativeCrossEngineComparisonTest",
    "search": "ui.NativePostgresDataSearchWindowTest",
    "toolbar": "ui.QueryEngineToolbarWindowTest",
    "structure": "db.MigrationSandboxServiceTest",
    "project-catalog": "ui.SqlProjectPanelTest",
    "mcp-catalog": "db.NativePostgresMcpCatalogTest",
    "checkpoint-crash": "db.SandboxProvidersTest",
}


def run_fixture(args, folder):
    compiler = Path(shutil.which("javac")).resolve()
    java = compiler.with_name("java" + SUFFIX)
    data = folder / "data"
    classes = folder / "classes"
    classes.mkdir()
    driver = args.jdbc_driver.resolve(strict=True)
    jar = args.jar.resolve(strict=True)
    libraries = args.libraries.resolve(strict=True)
    scenario = SCENARIOS[args.scenario]
    sources = [TESTS / (scenario.replace(".", "/") + ".java")]
    if args.scenario == "diagram":
        sources.append(TESTS / "db" / "ComparisonAndSymbolsTest.java")
    if args.scenario == "toolbar":
        sources.append(TESTS / "db" / "ComparisonAndSymbolsTest.java")
    if args.scenario == "structure":
        sources.append(TESTS / "MetadataFixture.java")
    if args.scenario == "routine":
        sources.append(TESTS / "ui" / "NativeRoutineSignatureWindowTest.java")
    if args.scenario == "backup":
        sources.append(TESTS / "ui" / "NativePostgresBackupRehearsalWindowTest.java")
    if args.scenario in {"staging", "checkpoint-crash"}:
        sources.extend(TESTS / "db" / (name + ".java") for name in (
            "SandboxProvidersTest", "NativeCheckpointLoadTest", "NativePostgresDiagramForeignKeysTest",
        ))
        sources = list(dict.fromkeys(sources))
    if args.scenario == "locks":
        sources.append(TESTS / "ui" / "NativePostgresLockMonitorWindowTest.java")
    if args.scenario == "create-database":
        sources.extend((TESTS / "ui" / "NativeDatabaseCreationWindowTest.java", TESTS / "db" / "ComparisonAndSymbolsTest.java"))
    classpath = os.pathsep.join(str(path) for path in (classes, jar, libraries / "*", driver))
    subprocess.run([compiler, "--release", "17", "-encoding", "UTF-8", "-cp", classpath,
                    "-d", classes, *sources], check=True, timeout=90)

    password = uuid.uuid4().hex
    secret = folder / "init-secret"
    secret.write_text(password + "\n", encoding="ascii")
    pg = args.pg_bin.resolve(strict=True)
    subprocess.run([pg / ("initdb" + SUFFIX), "-A", "scram-sha-256", "--no-locale",
                    "-E", "UTF8", "-U", "qa", "--pwfile", secret, "-D", data],
                   stdout=subprocess.DEVNULL, check=True, timeout=45, creationflags=NO_WINDOW)
    secret.unlink()
    config = folder / "tls.cnf"
    config.write_text("[req]\ndistinguished_name = dn\n[dn]\n[v3]\n"
                      "basicConstraints=critical,CA:TRUE\nsubjectAltName=DNS:localhost\n", encoding="ascii")
    key = folder / "server.key"
    subprocess.run([args.openssl, "req", "-x509", "-nodes", "-newkey", "rsa:2048", "-days", "2",
                    "-subj", "/CN=localhost", "-config", config, "-extensions", "v3",
                    "-keyout", key, "-out", folder / "server.crt"],
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                   check=True, timeout=30, creationflags=NO_WINDOW)
    key.chmod(0o600)
    with socket.socket() as local:
        local.bind(("127.0.0.1", 0))
        port = local.getsockname()[1]
    with (data / "postgresql.conf").open("a", encoding="utf-8") as settings:
        settings.write(f"\nlisten_addresses='127.0.0.1'\nport={port}\nunix_socket_directories=''\nssl=on\n"
                       "ssl_cert_file='../server.crt'\nssl_key_file='../server.key'\n")
    server_log = folder / "postgres.log"
    with server_log.open("wb") as log:
        with subprocess.Popen([pg / ("postgres" + SUFFIX), "-D", data], stdout=log, stderr=log,
                              creationflags=NO_WINDOW) as server:
            try:
                deadline = time.monotonic() + 20
                while time.monotonic() < deadline:
                    if server.poll() is not None:
                        raise RuntimeError(server_log.read_text(errors="replace"))
                    try:
                        with socket.create_connection(("127.0.0.1", port), 0.25):
                            break
                    except OSError:
                        time.sleep(0.1)
                else:
                    raise TimeoutError("The temporary PostgreSQL server did not start")
                if args.scenario == "cross-sync":
                    env = dict(os.environ, ADISDB_NATIVE_QA_PASSWORD=password, ADISDB_QA_PG_PORT=str(port),
                               ADISDB_QA_PG_FOLDER=str(folder), ADISDB_QA_PG_DRIVER=str(driver))
                    subprocess.run([sys.executable, ROOT / "tools" / "verify-mariadb-desktop.py",
                                    "--scenario", "cross-sync", "--engine", "mysql", "--server-bin", args.mysql_bin,
                                    "--jdbc-driver", args.mysql_driver, "--jar", jar, "--libraries", libraries],
                                   check=True, env=env, timeout=240)
                    return
                heap = {"devops": "-Xmx128m", "transfer-cancel": "-Xmx128m", "paging": "-Xmx96m"}.get(args.scenario, "-Xmx512m")
                test_args = [str(port), folder, driver]
                options = []
                if args.scenario == "structure":
                    test_args = ["--structure", "POSTGRESQL", str(port), folder]
                if args.scenario == "performance-baseline":
                    heap = "-Xmx256m"
                    test_args.extend(("postgresql", args.sqlite_driver.resolve(strict=True)))
                if args.scenario == "backup-tasks":
                    test_args = ["postgres", *test_args, args.h2_driver.resolve(strict=True)]
                if args.scenario == "checkpoint-crash":
                    test_args = ["--postgres-crash-fixture", *test_args, folder / "crash-result"]
                    options.extend((
                        f"-Dadisdb.test.sqlite.driver={args.sqlite_driver.resolve(strict=True)}",
                        f"-Dadisdb.test.checkpoint.rows={args.checkpoint_rows}",
                        f"-Dadisdb.test.checkpoint.batch={args.checkpoint_batch}",
                        f"-Dadisdb.test.checkpoint.beforeCommit={str(args.before_commit).lower()}",
                        f"-Dadisdb.test.checkpoint.batchWritten={str(args.batch_written).lower()}",
                        f"-Dadisdb.test.checkpoint.concurrentStress={str(args.concurrent_stress).lower()}",
                    ))
                route = (runpy.run_path(str(ROOT / "tools/checkpoint-delay-relay.py"))["interrupted_route"](port, folder)
                         if args.cut_network else nullcontext((None, None)))
                fixture_env = dict(os.environ, ADISDB_NATIVE_QA_PASSWORD=password, ADISDB_QA_PG_BIN=str(pg))
                if args.promotion_receipts:
                    receipts = args.promotion_receipts.resolve()
                    receipts.mkdir(parents=True)
                    bundle = folder / "promotion-package"
                    shutil.copytree(libraries, bundle / "lib")
                    (bundle / "drivers").mkdir()
                    shutil.copy2(driver, bundle / "drivers" / driver.name)
                    app = shutil.copy2(jar, bundle / "nexodb-studio.jar")
                    revision = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
                    fixture_env.update(ADISDB_QA_CI_REPORTS=str(receipts), ADISDB_QA_CI_JAR=str(app),
                                       ADISDB_QA_CI_REVISION=revision, ADISDB_QA_CI_PYTHON=sys.executable,
                                       ADISDB_QA_CI_RUNNER=str(ROOT / "tools" / "run-migration-promotion.py"))
                if args.scenario == "mcp-catalog":
                    fixture_env["ADISDB_MCP_POSTGRES_PASSWORD"] = uuid.uuid4().hex
                with route as (relay_port, _):
                    if relay_port:
                        options.append(f"-Dadisdb.test.checkpoint.relayPort={relay_port}")
                    test_command = [java, heap, f"-Djava.io.tmpdir={folder}", "-Dfile.encoding=UTF-8", "-Dnexodb.disableDraftPersistence=true",
                                *options,
                                *(["-Dnexodb.test.databaseCreationWindow=true"] if args.scenario == "create-database" else []),
                                f"-Dsun.java2d.uiScale={args.scale}", "-cp", classpath, "com.nexodb." + scenario,
                                *test_args]
                    result = subprocess.run(test_command, capture_output=True,
                                            timeout=900 if args.scenario == "performance-baseline" else
                                            300 if args.checkpoint_rows > 301 else 120,
                                            creationflags=NO_WINDOW, env=fixture_env)
                    sys.stdout.buffer.write(result.stdout)
                    sys.stderr.buffer.write(result.stderr)
                    if result.returncode:
                        raise SystemExit(result.returncode)
                    if args.scenario == "mcp-catalog":
                        clients = [sys.executable, ROOT / "tools/verify-mcp-catalog.py", java, jar, folder, str(port), driver]
                        if args.mcp_sdk_dir:
                            clients.extend(("--sdk-dir", args.mcp_sdk_dir.resolve(strict=True)))
                        subprocess.run(clients, check=True, timeout=90, env=fixture_env)
                        subprocess.run([*test_command, "verify"], check=True, timeout=25, env=fixture_env)
            finally:
                if server.poll() is None:
                    try:
                        subprocess.run([pg / ("pg_ctl" + SUFFIX), "-D", data, "-w", "-t", "15", "stop", "-m", "fast"],
                                       stdout=subprocess.DEVNULL, timeout=20, creationflags=NO_WINDOW, check=True)
                        server.wait(5)
                    finally:
                        if server.poll() is None:
                            server.kill()
                            server.wait(5)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pg-bin", type=Path, required=True)
    parser.add_argument("--jdbc-driver", type=Path, required=True)
    parser.add_argument("--h2-driver", type=Path)
    parser.add_argument("--sqlite-driver", type=Path)
    parser.add_argument("--cut-network", action="store_true", help="Drop the reply to COMMIT in the local checkpoint fixture")
    parser.add_argument("--concurrent-stress", action="store_true", help="Block and cancel two retries while reading the catalog")
    parser.add_argument("--checkpoint-rows", type=int, default=301, help="Synthetic rows per table")
    parser.add_argument("--checkpoint-batch", type=int, default=1, help="Full batch whose commit is interrupted")
    failure_point = parser.add_mutually_exclusive_group()
    failure_point.add_argument("--before-commit", action="store_true", help="Terminate the writer before confirming the selected batch")
    failure_point.add_argument("--batch-written", action="store_true", help="Terminate after writing the batch, before recording commit intent")
    parser.add_argument("--mysql-bin", type=Path)
    parser.add_argument("--mysql-driver", type=Path)
    parser.add_argument("--jar", type=Path, default=ROOT / "build" / "nexodb-studio.jar")
    parser.add_argument("--libraries", type=Path, default=ROOT / "build" / "lib")
    parser.add_argument("--openssl", default="openssl")
    parser.add_argument("--scale", choices=("1", "1.25", "1.5", "2"), default="1")
    parser.add_argument("--scenario", choices=SCENARIOS, default="diagram")
    parser.add_argument("--promotion-receipts", type=Path, help="Save CI receipts from the staging fixture")
    parser.add_argument("--mcp-sdk-dir", type=Path, help="Optional local MCP Python SDK for the catalog fixture")
    args = parser.parse_args()
    if args.mcp_sdk_dir and args.scenario != "mcp-catalog":
        parser.error("--mcp-sdk-dir requires --scenario mcp-catalog")
    if not shutil.which("javac"):
        parser.error("A JDK with javac is required")
    if args.scenario == "backup-tasks" and args.h2_driver is None:
        parser.error("--h2-driver is required for the cross-engine fixture")
    if args.scenario == "checkpoint-crash" and args.sqlite_driver is None:
        parser.error("--sqlite-driver is required for the commit recovery fixture")
    if args.scenario == "performance-baseline" and args.sqlite_driver is None:
        parser.error("--sqlite-driver is required for the performance baseline")
    if args.cut_network and args.scenario != "checkpoint-crash":
        parser.error("--cut-network requires --scenario checkpoint-crash")
    if args.concurrent_stress and not args.cut_network:
        parser.error("--concurrent-stress requires --cut-network")
    if (args.checkpoint_rows, args.checkpoint_batch, args.before_commit, args.batch_written) != (301, 1, False, False):
        if args.scenario != "checkpoint-crash":
            parser.error("Checkpoint volume and failure point require --scenario checkpoint-crash")
        if not 301 <= args.checkpoint_rows <= 50_000 or not 1 <= args.checkpoint_batch <= args.checkpoint_rows // 250:
            parser.error("Use 301–50000 rows and an existing full batch of 250 rows")
        if args.cut_network and (args.before_commit or args.batch_written):
            parser.error("--cut-network drops a COMMIT reply and cannot be combined with a pre-commit failure")
    if args.scenario == "cross-sync" and (not WINDOWS or args.mysql_bin is None or args.mysql_driver is None):
        parser.error("The cross-sync fixture requires Windows, --mysql-bin and --mysql-driver")
    with tempfile.TemporaryDirectory(prefix="adisdb-pg128-") as folder:
        run_fixture(args, Path(folder))


if __name__ == "__main__":
    main()
