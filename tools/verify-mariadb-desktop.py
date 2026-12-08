"""Run desktop scenarios on a fresh Windows MariaDB or MySQL instance."""
import argparse
import os
from pathlib import Path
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
    "editor": "NativeMariaDbEditorCancellationTest",
    "diagram": "NativeMariaDbCatalogRelationshipTest",
    "sync": "NativeMysqlRowSynchronizationTest",
    "routine": "NativeMysqlRoutineSignatureTest",
}

SYNC_SUPPORT = ["SandboxProvidersTest.java", "NativeCheckpointLoadTest.java", "NativePostgresDiagramForeignKeysTest.java"]

def server_commands(bin_dir, folder, data, port, password, engine):
    if engine == "mysql":
        init = folder / "init.sql"
        account = "'adisdb_fixture'@'127.0.0.1'"
        init.write_text(f"CREATE USER {account} IDENTIFIED BY '{password}';\n"
                        "CREATE ROLE adisdb_sync_review_role;\n"
                        f"GRANT adisdb_sync_review_role TO {account};\n"
                        f"GRANT ALL ON adisdb_sync.* TO {account};\n"
                        f"GRANT ALL ON adisdb_sync_restore.* TO {account};\n"
                        f"GRANT SHUTDOWN ON *.* TO {account};\n", encoding="ascii")
        base = [bin_dir / "mysqld.exe", "--no-defaults", f"--basedir={bin_dir.parent}",
                f"--datadir={data}", f"--log-error={folder / 'server.log'}"]
        return (base + ["--initialize-insecure"],
                base + ["--no-monitor", "--skip-name-resolve", "--mysqlx=OFF",
                        "--bind-address=127.0.0.1", f"--port={port}", "--skip-log-bin", f"--init-file={init}"],
                "adisdb_fixture", "ssl-mode=REQUIRED\n")
    return ([bin_dir / "mysql_install_db.exe", f"--datadir={data}", f"--port={port}", f"--password={password}"],
            [bin_dir / "mysqld.exe", f"--defaults-file={data / 'my.ini'}", f"--basedir={bin_dir.parent}",
             f"--datadir={data}", "--innodb-use-native-aio=0", "--bind-address=127.0.0.1", f"--port={port}",
             f"--log-error={folder / 'server.log'}"],
            "root", "")


def exercise(bin_dir, app, driver, test, libraries, scenario, engine="mariadb", sqlite_driver=None):
    java_compiler = Path(shutil.which("javac")).resolve()
    password = secrets.token_hex(24)
    with tempfile.TemporaryDirectory(prefix="adisdb-maria-editor-") as tmp:
        folder = Path(tmp)
        data = folder / "data"
        classes = folder / "classes"
        classes.mkdir()
        cp = os.pathsep.join(map(str, (classes, app, libraries / "*")))
        sources = [test]
        if scenario == "sync":
            sources += [ROOT / "tests" / "com" / "nexodb" / "db" / name for name in SYNC_SUPPORT]
        subprocess.run([java_compiler, "--release", "17", "-encoding", "UTF-8", "-cp", cp,
                        "-d", classes, *sources], check=True, timeout=60)
        with socket.socket() as reserve:
            reserve.bind(("127.0.0.1", 0))
            port = reserve.getsockname()[1]
        initialize, start, user, tls = server_commands(bin_dir, folder, data, port, password, engine)
        bootstrap = subprocess.run(initialize, capture_output=True, timeout=90, creationflags=WINDOWLESS)
        if bootstrap.returncode:
            raise RuntimeError(bootstrap.stderr.decode(errors="replace").replace(password, "[REDACTED]"))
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
            env = dict(os.environ, ADISDB_MARIA_EDITOR_PASSWORD=password, APPDATA=str(folder), LOCALAPPDATA=str(folder))
            headless = "-Djava.awt.headless=false" if scenario == "diagram" else "-Djava.awt.headless=true"
            package = "db" if scenario in {"sync", "routine"} else "ui"
            options = [f"-Dadisdb.test.sqlite.driver={sqlite_driver}"] if sqlite_driver else []
            try:
                attempt = subprocess.run([java_compiler.with_name("java.exe"), "-Dfile.encoding=UTF-8", headless, *options,
                                          "-Dflatlaf.uiScale=2",
                                          "-Dnexodb.disableDraftPersistence=true", "-cp", cp,
                                          f"com.nexodb.{package}." + SCENARIOS[scenario],
                                          str(port), folder, driver, engine], capture_output=True, timeout=160 if scenario == "sync" else 75, cwd=folder,
                                         env=env, creationflags=WINDOWLESS)
            except subprocess.TimeoutExpired as error:
                if error.stdout:
                    print(error.stdout.decode("utf-8", errors="replace").replace(password, "[REDACTED]"), end="")
                if error.stderr:
                    print(error.stderr.decode("utf-8", errors="replace").replace(password, "[REDACTED]"), file=sys.stderr)
                raise TimeoutError("The isolated database scenario did not finish in time") from None
            print(attempt.stdout.decode("utf-8", errors="replace").replace(password, "[REDACTED]"), end="")
            if attempt.returncode:
                raise RuntimeError(attempt.stderr.decode("utf-8", errors="replace").replace(password, "[REDACTED]"))
        except Exception:
            if log_path.is_file():
                print(log_path.read_text(encoding="utf-8", errors="replace")[-2000:]
                      .replace(password, "[REDACTED]"), file=sys.stderr)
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
    parser.add_argument("--jar", type=Path, default=ROOT / "build" / "nexodb-studio.jar")
    parser.add_argument("--libraries", type=Path, default=ROOT / "build" / "lib")
    parser.add_argument("--test-source", type=Path)
    parser.add_argument("--scenario", choices=SCENARIOS, default="editor")
    parser.add_argument("--engine", choices=("mariadb", "mysql"), default="mariadb")
    args = parser.parse_args()
    if os.name != "nt" or not shutil.which("javac"):
        parser.error("Windows database binaries and the Java compiler are required")
    if args.engine == "mysql" and args.scenario not in {"sync", "routine"}:
        parser.error("MySQL is supported for the synchronization and routine scenarios")
    package = "db" if args.scenario in {"sync", "routine"} else "ui"
    source = args.test_source or ROOT / "tests" / "com" / "nexodb" / package / (SCENARIOS[args.scenario] + ".java")
    exercise(args.server_bin.resolve(strict=True), args.jar.resolve(strict=True), args.jdbc_driver.resolve(strict=True),
             source.resolve(strict=True), args.libraries.resolve(strict=True), args.scenario, args.engine,
             args.sqlite_driver.resolve(strict=True) if args.sqlite_driver else None)
