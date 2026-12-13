"""Verify AdisDB with an official MongoDB Java driver and a temporary MongoDB process."""
import argparse
from contextlib import contextmanager
import os
from pathlib import Path
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import uuid
from nosql_tls_fixture import create as create_test_cas


ROOT = Path(__file__).resolve().parent.parent
TEST = ROOT / "labs/mongo/NativeMongoExplainTest.java"
GRAPHICAL_TEST = ROOT / "labs/mongo/NativeMongoExplainWindowTest.java"
CANCELLATION_TEST = ROOT / "tests/com/nexodb/ui/NoSqlCancellationWindowTest.java"
NO_WINDOW = getattr(subprocess, "CREATE_NO_WINDOW", 0)


def port():
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


@contextmanager
def server(mongod, data, log, bind, authentication, tls):
    args = [mongod, "--bind_ip", "127.0.0.1", "--port", str(bind), "--dbpath", data,
            "--logpath", log, "--auth" if authentication else "--noauth"]
    if tls:
        args += ["--tlsMode", "requireTLS", "--tlsAllowConnectionsWithoutCertificates",
                 "--tlsCAFile", tls / "trusted.pem", "--tlsCertificateKeyFile", tls / "mongo-server.pem"]
    process = subprocess.Popen(args, creationflags=NO_WINDOW, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        deadline = time.monotonic() + 28
        while time.monotonic() < deadline:
            if process.poll() is not None:
                raise RuntimeError(f"MongoDB exited during bootstrap ({process.returncode})")
            try:
                with socket.create_connection(("127.0.0.1", bind), 0.4):
                    break
            except OSError:
                time.sleep(.12)
        else:
            raise TimeoutError("MongoDB did not start on its test port")
        yield process
        process.wait(timeout=23)
        if process.returncode:
            raise RuntimeError(f"The temporary MongoDB process exited with {process.returncode}")
    finally:
        if process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=8)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait(timeout=8)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mongod", type=Path, required=True)
    parser.add_argument("--drivers", type=Path, required=True)
    parser.add_argument("--libraries", type=Path, default=ROOT / "build/lib")
    parser.add_argument("--jar", type=Path, required=True)
    parser.add_argument("--baseline-jar", type=Path)
    parser.add_argument("--report", type=Path, required=True)
    parser.add_argument("--graphical", action="store_true")
    parser.add_argument("--tls-openssl", type=Path, help="Run the fixture with TLS using this OpenSSL executable")
    args = parser.parse_args()
    compiler = Path(shutil.which("javac")).resolve()
    java = compiler.with_name("java" + compiler.suffix)
    drivers = args.drivers.resolve(strict=True)
    libraries = args.libraries.resolve(strict=True)
    journal = args.report.resolve()
    journal.mkdir(parents=True, exist_ok=True)
    app = args.jar.resolve(strict=True)
    if args.baseline_jar:
        baseline = args.baseline_jar.resolve(strict=True)
    else:
        baseline = None
    fixture_root = journal / "fixtures"
    fixture_root.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="adisdb-mongo-native-", dir=fixture_root) as temporary:
        root = Path(temporary)
        classes = root / "classes"
        classes.mkdir()
        data = root / "data"
        data.mkdir()
        classpath = os.pathsep.join((str(classes), str(app), str(drivers / "*"), str(libraries / "*")))
        subprocess.run([compiler, "--release", "17", "-encoding", "UTF-8", "-cp", classpath,
                        "-d", classes, TEST, GRAPHICAL_TEST, CANCELLATION_TEST], check=True, timeout=60)
        env = dict(os.environ, ADISDB_MONGO_QA_SECRET=uuid.uuid4().hex,
                   ADISDB_QA_MONGO_PREVIEW=str(journal / "mongo-plan.png"))
        tls = root / "tls" if args.tls_openssl else None
        if tls:
            create_test_cas(tls, args.tls_openssl.resolve(strict=True))
            env["ADISDB_MONGO_QA_TLS"] = str(tls)
        bind = port()
        scenarios = [("seed", app)]
        if baseline:
            scenarios.append(("baseline", baseline))
        scenarios.append(("verify", app))
        for stage, jar in scenarios:
            with server(args.mongod.resolve(strict=True), data, journal / (stage + "-server.log"), bind,
                        authentication=stage != "seed", tls=tls):
                cp = os.pathsep.join((str(classes), str(jar), str(drivers / "*"), str(libraries / "*")))
                headed = args.graphical and stage == "verify"
                result = subprocess.run([java, f"-Djava.awt.headless={str(not headed).lower()}",
                                "-Dflatlaf.uiScale=2", "-Dfile.encoding=UTF-8",
                                f"-Duser.home={root}", f"-Dnexodb.settingsFile={root / 'settings.properties'}",
                                "-cp", cp, "com.nexodb.db.NativeMongoExplainTest", stage, str(bind), data, drivers],
                               capture_output=True, timeout=70, env=env, creationflags=NO_WINDOW)
                sys.stdout.buffer.write(result.stdout)
                sys.stderr.buffer.write(result.stderr)
                result.check_returncode()
        if args.graphical:
            cancelled = subprocess.run([java, "-Dflatlaf.uiScale=2", "-Dfile.encoding=UTF-8", f"-Duser.home={root}",
                                        f"-Dnexodb.settingsFile={root / 'cancellation-settings.properties'}", "-cp", classpath,
                                        "com.nexodb.ui.NoSqlCancellationWindowTest", drivers],
                                       capture_output=True, timeout=65, creationflags=NO_WINDOW)
            sys.stdout.buffer.write(cancelled.stdout)
            sys.stderr.buffer.write(cancelled.stderr)
            cancelled.check_returncode()
    print("MongoDB fixture stopped and removed.", flush=True)


if __name__ == "__main__":
    main()
