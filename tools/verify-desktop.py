"""Run the desktop regression suite and smoke-test the release package on its native OS."""
import argparse
import hashlib
import json
import os
import platform
import shutil
import subprocess
import tempfile
import urllib.request
import zipfile
from contextlib import contextmanager
from pathlib import Path
from urllib.parse import urlparse
from release_evidence import digest as sha256, evidence_release, package_evidence

ROOT = Path(__file__).resolve().parent.parent
BUILD = ROOT / "build"
MAVEN = "https://repo.maven.apache.org/maven2/"
DRIVERS = {
    "h2-test.jar": (
        "com/h2database/h2/2.4.240/h2-2.4.240.jar",
        "29b70e427cc1c40cdc376283adbb0cc62853073797bb5fe5761f81fe73d57ce0",
    ),
    "sqlite-test.jar": (
        "org/xerial/sqlite-jdbc/3.51.0.0/sqlite-jdbc-3.51.0.0.jar",
        "b0ca8cf80d6eff80ee18aa6e8a6aa72f697af0bf9c822c4b2ad9e35c7a3146e1",
    ),
}
FIXTURES = (
    "db.AiProposalReviewTest",
    "db.JdbcSessionTest",
    "db.ManagedConnectionTest",
    "db.SshTunnelTest",
    "db.PortableBackupServiceTest",
    "db.H2BackupRelationshipsTest",
    "db.SqliteBackupTriggersTest",
    "db.BackupCliTest",
    "db.QueryEditIntegrationTest",
    "db.ScheduledMigrationTest",
    "db.DatabaseTableMaintenanceTest",
    "db.MigrationSandboxServiceTest",
    "db.SqlColumnCompletionTest",
    "tools.TaskCliTest",
    "ui.ConnectionFeedbackTest",
    "ui.BackgroundOperationsPanelTest",
    "ui.DevOpsCancellationTest",
    "ui.DiagramAsyncExportTest",
    "ui.CompletionInteractionTest",
    "ui.QuerySafetyTest",
    "ui.TableCopyStagingTest",
    "update.UpdateServiceTest",
    "util.BackgroundOperationsTest",
    "util.SecureDownloadTest",
)


def ensure_drivers(build):
    build.mkdir(parents=True, exist_ok=True)
    for name, (remote, expected) in DRIVERS.items():
        path = build / name
        if path.is_file() and sha256(path) == expected:
            continue
        with urllib.request.urlopen(MAVEN + remote, timeout=30) as stream:
            data = stream.read(30_000_001)
        if hashlib.sha256(data).hexdigest() != expected:
            raise ValueError(f"Driver checksum mismatch: {name}")
        path.write_bytes(data)


def java_tools():
    compiler = shutil.which("javac")
    if not compiler:
        raise RuntimeError("The desktop tests require a JDK with javac")
    compiler = Path(compiler).resolve()
    runtime = compiler.with_name("java.exe" if os.name == "nt" else "java")
    if not runtime.is_file():
        raise RuntimeError(f"The java runtime is missing from the JDK at {compiler.parent}")
    return compiler, runtime


def regressions(build):
    javac, java = java_tools()
    ensure_drivers(build)
    with tempfile.TemporaryDirectory(prefix="adisdb-desktop-tests-") as directory:
        classpath = os.pathsep.join(str(path) for path in (
            Path(directory), build / "nexodb-studio.jar", build / "lib" / "*",
            build / "h2-test.jar", build / "sqlite-test.jar",
        ))
        tests = ROOT / "tests" / "com" / "nexodb"
        sources = [
            tests / "MetadataFixture.java",
            tests / "db" / "ComparisonAndSymbolsTest.java",
            tests / "db" / "NativePostgresDiagramForeignKeysTest.java",
            tests / "ui" / "AppearanceTest.java",
            tests / "ui" / "AppearanceZoomTest.java",
            tests / "ui" / "DiagramToolbarTest.java",
            tests / "ui" / "ButtonContrastTest.java",
        ]
        sources.extend(tests / (name.replace(".", "/") + ".java") for name in FIXTURES)
        subprocess.run([javac, "--release", "17", "-encoding", "UTF-8", "-cp", classpath,
                        "-d", directory, *map(str, sources)], cwd=ROOT, check=True)
        for test in FIXTURES:
            subprocess.run([java, "-Djava.awt.headless=true", "-Dfile.encoding=UTF-8",
                            "-Dnexodb.disableDraftPersistence=true",
                            "-Dadisdb.sqlite.driver=" + str(build / "sqlite-test.jar"),
                            "-Dnexodb.test.h2Jar=" + str(build / "h2-test.jar"),
                            "-cp", classpath, "com.nexodb." + test], cwd=ROOT, check=True)
        for scale in ("1", "1.25", "1.5", "2"):
            for test in ("AppearanceTest", "DiagramToolbarTest"):
                subprocess.run([java, "-Djava.awt.headless=true", "-Dfile.encoding=UTF-8",
                                "-Dnexodb.disableDraftPersistence=true", f"-Dflatlaf.uiScale={scale}",
                                "-Dnexodb.test.h2Jar=" + str(build / "h2-test.jar"), "-cp", classpath,
                                "com.nexodb.ui." + test], cwd=ROOT, check=True, timeout=45)
        for zoom in ([], ["80"], ["85"], ["90"], ["125"], ["default"], ["invalid"]):
            subprocess.run([java, "-Djava.awt.headless=true", "-Dfile.encoding=UTF-8",
                            "-Dnexodb.disableDraftPersistence=true", "-cp", classpath,
                            "com.nexodb.ui.AppearanceZoomTest", *zoom], cwd=ROOT, check=True, timeout=45)


def graphical_regressions(build, packaged_app=None, packaged_java=None):
    javac, java = java_tools()
    app = packaged_app if packaged_app is not None else build
    if packaged_java is not None:
        java = packaged_java
    ensure_drivers(build)
    with tempfile.TemporaryDirectory(prefix="adisdb-graphical-test-") as directory:
        scratch = Path(directory)
        classpath = os.pathsep.join(str(path) for path in (
            scratch, app / "nexodb-studio.jar", app / "lib" / "*", build / "h2-test.jar", build / "sqlite-test.jar",
        ))
        tests = ROOT / "tests" / "com" / "nexodb"
        scenarios = (
            ("WorkspaceWindowTest", "default"),
            ("DiagramToolbarTest", "1"),
            ("DiagramToolbarTest", "2"),
            ("DiagramCardSizingTest", "1.25"),
            ("AppearanceTest", "2"),
            ("LanguageWindowTest", "1.25"),
            ("ComparisonWindowTest", "1.25"),
            ("MappedComparisonWindowTest", "2"),
            ("DevOpsCompactWindowTest", "2"),
            ("BackgroundOperationsPanelTest", "2"),
            ("CommandPaletteWindowTest", "2"),
            ("AiRequestReviewWindowTest", "2"),
            ("DataSearchWindowTest", "2"),
            ("QueryCommandBarWindowTest", "2"),
            ("QueryEngineToolbarWindowTest", "2"),
            ("FederatedEditWindowTest", "2"),
            ("CompletionStartupWindowTest", "1"),
        )
        sources = [tests / "MetadataFixture.java", tests / "ui" / "ButtonContrastTest.java",
                   tests / "db" / "ComparisonAndSymbolsTest.java"]
        sources.extend(tests / "ui" / f"{test}.java" for test in dict.fromkeys(name for name, _ in scenarios))
        subprocess.run([javac, "--release", "17", "-encoding", "UTF-8", "-cp", classpath,
                        "-d", scratch, *map(str, sources)], cwd=ROOT, check=True)
        if platform.system() == "Darwin":
            scenarios += (("QueryCommandBarWindowTest", "default"), ("AiRequestReviewWindowTest", "default"))
        for test, scale in scenarios:
            profile = scratch / f"{test}-{scale}"
            profile.mkdir()
            env = dict(os.environ, APPDATA=str(profile), LOCALAPPDATA=str(profile), XDG_CONFIG_HOME=str(profile))
            scale_option = ("-Dadisdb.test.applyDefaultZoom=true" if scale == "default" else f"-Dflatlaf.uiScale={scale}")
            subprocess.run([java, "-Djava.awt.headless=false", "-Dfile.encoding=UTF-8",
                            "-Dnexodb.disableDraftPersistence=true", scale_option,
                            f"-Duser.home={profile}", f"-Dnexodb.settingsFile={profile / 'settings.properties'}",
                            f"-Dnexodb.test.h2Jar={build / 'h2-test.jar'}",
                            f"-Dadisdb.sqlite.driver={build / 'sqlite-test.jar'}",
                            "-cp", classpath, "com.nexodb.ui." + test],
                           cwd=profile, env=env, check=True, timeout=60)


def host_package(dist, *, previous=False, manifest=None):
    systems = {"Windows": "windows", "Linux": "linux", "Darwin": "macos"}
    cpus = {"amd64": "x64", "x86_64": "x64", "aarch64": "arm64", "arm64": "arm64"}
    system = systems[platform.system()]
    key = f"{system}-{cpus[platform.machine().lower()]}"
    if manifest is None:
        manifest = json.loads((dist / "update-manifest.json").read_text(encoding="utf-8-sig"))
    expected_version = (ROOT / "VERSION").read_text(encoding="utf-8-sig").strip()
    if not previous and manifest["version"] != expected_version:
        raise ValueError(f"Manifest reports {manifest['version']} instead of VERSION {expected_version}")
    asset = manifest["platforms"][key]
    package = dist / Path(urlparse(asset["downloadUrl"]).path).name
    if sha256(package) != asset["sha256"] or package.stat().st_size != asset["sizeBytes"]:
        raise ValueError(f"Invalid package: {package.name}")
    return system, key, manifest["version"], package


def macos_graphical_regressions(build, dist):
    if platform.system() != "Darwin":
        raise ValueError("The macOS package window test requires macOS")
    packaged_graphical_regressions(build, dist, check_launch=False)


def macos_transition(build, dist, previous_dist):
    if platform.system() != "Darwin":
        raise ValueError("The full macOS package transition requires macOS")
    _, _, _, package = host_package(dist)
    _, _, previous_version, previous = host_package(previous_dist, previous=True)
    javac, java = java_tools()
    app = build / "nexodb-studio.jar"
    source = ROOT / "tests/com/nexodb/update/UpdateServiceTest.java"
    with tempfile.TemporaryDirectory(prefix="adisdb-macos-transition-") as classes:
        subprocess.run([javac, "--release", "17", "-encoding", "UTF-8", "-cp", app,
                        "-d", classes, source], cwd=ROOT, check=True, timeout=60)
        subprocess.run([java, "-Djava.awt.headless=true", "-cp", os.pathsep.join((classes, str(app))),
                        "com.nexodb.update.UpdateServiceTest", "--verify-macos-transition",
                        previous, package, previous_version], cwd=ROOT, check=True, timeout=180)


@contextmanager
def native_package(dist, manifest=None):
    system, key, expected_version, package = host_package(dist, manifest=manifest)
    with tempfile.TemporaryDirectory(prefix="adisdb-native-package-") as directory:
        folder = Path(directory)
        if system == "linux":
            # dpkg validates the installation order in its own temporary database.
            (folder / "var/lib/dpkg").mkdir(parents=True)
            subprocess.run(["dpkg", f"--root={folder}", f"--log={folder / 'dpkg.log'}", "--force-not-root",
                            "--unpack", package], check=True)
            install = folder / "opt" / "nexodb-studio"
            app, java = install / "app", install / "runtime/bin/java"
            command = [java, "-jar", app / "nexodb-studio.jar"]
        elif system == "macos":
            subprocess.run(["/usr/bin/ditto", "-x", "-k", package, folder], check=True)
            contents = folder / "AdisDB.app" / "Contents"
            app, java = contents / "Resources/app", contents / "runtime/Contents/Home/bin/java"
            command = [contents / "MacOS/AdisDB"]
        else:
            with zipfile.ZipFile(package) as archive:
                archive.extractall(folder)
            app, java = folder / "app", None
            command = [folder / "AdisDB.exe"]
        yield system, key, expected_version, folder, app, java, command


def check_native_launch(system, key, expected_version, folder, app, command):
    result = subprocess.run([*command, "--cli", "version"], cwd=folder, capture_output=True,
                            text=True, encoding="utf-8", check=True, timeout=40)
    if system == "windows" and not result.stdout.strip():
        # The GUI launcher may suppress stdout. Check the CLI exit code as well.
        rejected = subprocess.run([*command, "--cli", "migration"], cwd=folder, capture_output=True, timeout=40)
        if rejected.returncode != 2:
            raise ValueError(f"{key}: bundled launcher did not return the expected CLI error")
        with zipfile.ZipFile(app / "nexodb-studio.jar") as jar:
            version = jar.read("com/nexodb/version.txt").decode("utf-8").strip()
    else:
        version = json.loads(result.stdout)["version"]
    if version != expected_version:
        raise ValueError(f"{key}: package reports {version} instead of {expected_version}")
    print(f"{key}: bundled runtime started AdisDB {version}", flush=True)


def package_smoke(dist):
    with native_package(dist) as (system, key, version, folder, app, _, command):
        check_native_launch(system, key, version, folder, app, command)


def packaged_graphical_regressions(build, dist, receipt_dir=None, revision=None, *, check_launch=True):
    release, platforms = evidence_release(dist, revision) if receipt_dir is not None else (None, None)
    manifest = None if release is None else {"version": release["version"], "platforms": platforms}
    with native_package(dist, manifest) as (system, key, version, folder, app, java, command):
        if receipt_dir is not None:
            receipt = receipt_dir / f"{key}.json"
            if receipt.exists() or not check_launch:
                raise ValueError(f"{key}: el recibo requiere una ejecución nueva con prueba del lanzador.")
            if sha256(app / "nexodb-studio.jar") != release["applicationJarSha256"]:
                raise ValueError(f"{key}: el JAR del paquete difiere del informe del candidato.")
        if check_launch:
            check_native_launch(system, key, version, folder, app, command)
        graphical_regressions(build, app, java)
        print(f"{key}: AdisDB {version} passed window tests with the packaged application", flush=True)
        if receipt_dir is not None:
            if evidence_release(dist, revision) != (release, platforms):
                raise ValueError(f"{key}: cambió el candidato durante la prueba.")
            receipt_dir.mkdir(parents=True, exist_ok=True)
            with receipt.open("x", encoding="utf-8") as file:
                json.dump(release | package_evidence(key, platforms[key]), file, indent=2)
                file.write("\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--build-root", type=Path, default=BUILD)
    parser.add_argument("--dist-root", type=Path, default=ROOT / "dist")
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--drivers-only", action="store_true")
    modes.add_argument("--graphical-only", action="store_true")
    modes.add_argument("--bundled-desktop", action="store_true")
    modes.add_argument("--bundled-macos", action="store_true")
    modes.add_argument("--previous-macos-dist", type=Path)
    parser.add_argument("--receipt-dir", type=Path)
    parser.add_argument("--revision")
    args = parser.parse_args()
    if (args.receipt_dir is None) != (args.revision is None) or (args.receipt_dir and not args.bundled_desktop):
        parser.error("--receipt-dir and --revision require --bundled-desktop and must be used together")
    if args.drivers_only:
        ensure_drivers(args.build_root.resolve())
    elif args.graphical_only:
        graphical_regressions(args.build_root.resolve())
    elif args.bundled_desktop:
        packaged_graphical_regressions(args.build_root.resolve(), args.dist_root.resolve(), args.receipt_dir, args.revision)
    elif args.bundled_macos:
        macos_graphical_regressions(args.build_root.resolve(), args.dist_root.resolve())
    elif args.previous_macos_dist:
        macos_transition(args.build_root.resolve(), args.dist_root.resolve(), args.previous_macos_dist.resolve())
    else:
        package_smoke(args.dist_root.resolve())
        regressions(args.build_root.resolve())
