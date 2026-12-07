"""Run desktop scenarios on a fresh Windows MariaDB instance."""
import argparse
import os
from pathlib import Path
import secrets
import shutil
import socket
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parent.parent
WINDOWLESS = getattr(subprocess, "CREATE_NO_WINDOW", 0)
SCENARIOS = {
    "editor": "NativeMariaDbEditorCancellationTest",
    "diagram": "NativeMariaDbCatalogRelationshipTest",
}

def exercise(bin_dir, app, driver, test, libraries, scenario):
    java_compiler = Path(shutil.which("javac")).resolve()
    password = secrets.token_hex(24)
    with tempfile.TemporaryDirectory(prefix="adisdb-maria-editor-") as tmp:
        folder = Path(tmp)
        data = folder / "data"
        classes = folder / "classes"
        classes.mkdir()
        cp = os.pathsep.join(map(str, (classes, app, libraries / "*")))
        subprocess.run([java_compiler, "--release", "17", "-encoding", "UTF-8", "-cp", cp,
                        "-d", classes, test], check=True, timeout=60)
        with socket.socket() as reserve:
            reserve.bind(("127.0.0.1", 0))
            port = reserve.getsockname()[1]
        bootstrap = subprocess.run([bin_dir / "mysql_install_db.exe", f"--datadir={data}",
                                    f"--port={port}", f"--password={password}"], capture_output=True,
                                   timeout=65, creationflags=WINDOWLESS)
        if bootstrap.returncode:
            raise RuntimeError(bootstrap.stderr.decode(errors="replace").replace(password, "[REDACTED]"))
        client = folder / "fixture-client.ini"
        client.write_text(f"[client]\nuser=root\npassword={password}\nhost=127.0.0.1\nport={port}\nprotocol=TCP\n",
                          encoding="ascii")
        log_path = folder / "server.log"
        server = subprocess.Popen([bin_dir / "mysqld.exe", f"--defaults-file={data / 'my.ini'}",
                                   f"--basedir={bin_dir.parent}", f"--datadir={data}",
                                   "--bind-address=127.0.0.1", f"--port={port}", f"--log-error={log_path}"],
                                  creationflags=WINDOWLESS)
        try:
            deadline = time.monotonic() + 15
            while time.monotonic() < deadline:
                if server.poll() is not None:
                    raise RuntimeError("The disposable MariaDB process stopped early")
                try:
                    with socket.create_connection(("127.0.0.1", port), 0.2):
                        break
                except OSError:
                    time.sleep(0.15)
            else:
                raise TimeoutError("The disposable MariaDB process did not start")
            env = dict(os.environ, ADISDB_MARIA_EDITOR_PASSWORD=password, APPDATA=str(folder), LOCALAPPDATA=str(folder))
            headless = "-Djava.awt.headless=true" if scenario == "editor" else "-Djava.awt.headless=false"
            attempt = subprocess.run([java_compiler.with_name("java.exe"), "-Dfile.encoding=UTF-8", headless,
                                      "-Dflatlaf.uiScale=2",
                                      "-Dnexodb.disableDraftPersistence=true", "-cp", cp,
                                      "com.nexodb.ui." + SCENARIOS[scenario],
                                      str(port), folder, driver], capture_output=True, timeout=45, cwd=folder,
                                     env=env, creationflags=WINDOWLESS)
            print(attempt.stdout.decode("utf-8", errors="replace").replace(password, "[REDACTED]"), end="")
            if attempt.returncode:
                raise RuntimeError(attempt.stderr.decode("utf-8", errors="replace").replace(password, "[REDACTED]"))
        finally:
            if server.poll() is None:
                try:
                    shutdown = subprocess.run([bin_dir / "mysqladmin.exe", f"--defaults-file={client}", "shutdown"],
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
    parser.add_argument("--jar", type=Path, default=ROOT / "build" / "nexodb-studio.jar")
    parser.add_argument("--libraries", type=Path, default=ROOT / "build" / "lib")
    parser.add_argument("--test-source", type=Path)
    parser.add_argument("--scenario", choices=SCENARIOS, default="editor")
    args = parser.parse_args()
    if os.name != "nt" or not shutil.which("javac"):
        parser.error("Windows MariaDB and the Java compiler are required")
    source = args.test_source or ROOT / "tests" / "com" / "nexodb" / "ui" / (SCENARIOS[args.scenario] + ".java")
    exercise(args.server_bin.resolve(strict=True), args.jar.resolve(strict=True), args.jdbc_driver.resolve(strict=True),
             source.resolve(strict=True), args.libraries.resolve(strict=True), args.scenario)
