"""Create short-lived test CAs and a localhost-only server certificate."""
import argparse
from pathlib import Path
import subprocess


def create(directory, openssl="openssl"):
    directory = Path(directory).resolve()
    directory.mkdir(parents=True, exist_ok=True)

    def run(*args):
        subprocess.run([openssl, *args], cwd=directory, check=True, capture_output=True, timeout=20)

    for name in ("trusted", "unrelated"):
        run("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2",
            "-subj", f"/CN=AdisDB fixture {name} CA", "-keyout", f"{name}.key", "-out", f"{name}.pem",
            "-addext", "basicConstraints=critical,CA:TRUE", "-addext", "keyUsage=critical,keyCertSign,cRLSign")
    run("req", "-new", "-newkey", "rsa:2048", "-nodes", "-subj", "/CN=localhost",
        "-keyout", "server.key", "-out", "server.csr")
    (directory / "server.ext").write_text(
        "basicConstraints=critical,CA:FALSE\nkeyUsage=critical,digitalSignature,keyEncipherment\n"
        "extendedKeyUsage=serverAuth,clientAuth\nsubjectAltName=DNS:localhost\n", encoding="ascii")
    run("x509", "-req", "-in", "server.csr", "-CA", "trusted.pem", "-CAkey", "trusted.key", "-CAcreateserial",
        "-days", "2", "-extfile", "server.ext", "-out", "server.crt")
    (directory / "mongo-server.pem").write_bytes(
        (directory / "server.crt").read_bytes() + (directory / "server.key").read_bytes())


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("directory", type=Path)
    cli.add_argument("--openssl", default="openssl")
    arguments = cli.parse_args()
    create(arguments.directory, arguments.openssl)
