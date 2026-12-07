"""Verify the bounded migration MCP transport through the actual AdisDB entry point."""
import argparse
import json
import os
from pathlib import Path
import queue
import shutil
import subprocess
import tempfile
import threading


def send(process, method, key=None, params=None):
    request = {"jsonrpc": "2.0", "method": method}
    if key is not None:
        request["id"] = key
    if params is not None:
        request["params"] = params
    process.stdin.write(json.dumps(request, ensure_ascii=False) + "\n")
    process.stdin.flush()


def start_reader(stream):
    messages = queue.Queue()

    def read():
        for line in stream:
            messages.put(line)
        messages.put(None)

    threading.Thread(target=read, daemon=True).start()
    return messages


def receive(messages, key):
    line = messages.get(timeout=15)
    if line is None:
        raise AssertionError("The MCP server closed the pipe")
    response = json.loads(line)
    assert response["jsonrpc"] == "2.0" and response["id"] == key
    return response


def read_approval(command, fixture):
    handshake = {"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {
        "protocolVersion": "2025-11-25", "capabilities": {}, "clientInfo": {"name": "verificador", "version": "1"}}}
    initialized = {"jsonrpc": "2.0", "method": "notifications/initialized"}
    call = {"jsonrpc": "2.0", "id": 2, "method": "tools/call", "params": {"name": "review_migration_artifact"}}
    frames = "".join(json.dumps(frame) + "\n" for frame in (handshake, initialized, call))
    result = subprocess.run([*command, "mcp", "migration-review", "H2", fixture], input=frames, check=True,
                            timeout=35, capture_output=True, text=True, encoding="utf-8")
    messages = [json.loads(line) for line in result.stdout.splitlines()]
    assert "fixture-only" not in result.stdout + result.stderr
    return messages[-1]["result"]["structuredContent"]["approvalVerified"]


def verify_approval(java, jar, h2, root):
    artifact = root / "approved"
    artifact.mkdir()
    up = artifact / "up.sql"
    up.write_text("CREATE TABLE fixture (id integer PRIMARY KEY);\n", encoding="utf-8")
    (artifact / "verify.sql").write_text("SELECT 1;\n", encoding="utf-8")
    (artifact / "down.sql").write_text("DROP TABLE fixture;\n", encoding="utf-8")
    (artifact / "metadata.json").write_text(json.dumps({"engine": "H2", "requiresApproval": True}), encoding="utf-8")
    source = Path(__file__).resolve().parent.parent / "labs" / "mcp" / "CreateMigrationApproval.java"
    subprocess.run([java, "--class-path", os.pathsep.join((str(jar), str(h2))), source, artifact], check=True,
                   timeout=55, text=True, encoding="utf-8", capture_output=True)
    command = [java, "-jar", jar, "--cli"]
    assert read_approval(command, artifact) is True
    up.write_text("CREATE TABLE fixture (id bigint PRIMARY KEY);\n", encoding="utf-8")
    assert read_approval(command, artifact) is False
    print("MCP approval: OK (real H2 sandbox evidence, hash drift rejected, no identity in the report)")


def verify(java, jar, fixture):
    up = fixture / "up.sql"
    original = "CREATE TABLE fixture (id integer, value varchar(30) DEFAULT 'fixture-only-string');\n"
    up.write_text(original, encoding="utf-8")
    (fixture / "verify.sql").write_text("SELECT COUNT(*) FROM fixture;\n", encoding="utf-8")
    command = [java, "-jar", jar, "--cli"]
    initial = subprocess.run([*command, "migration", "validate", "H2", fixture], check=True, timeout=25,
                             text=True, encoding="utf-8", capture_output=True)
    known = json.loads(initial.stdout)

    with subprocess.Popen([*command, "mcp", "migration-review", "H2", fixture], stdin=subprocess.PIPE,
                          stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, encoding="utf-8") as server:
        messages = start_reader(server.stdout)
        errors = start_reader(server.stderr)
        try:
            send(server, "server/discover", 1)
            assert receive(messages, 1)["error"]["code"] == -32601
            send(server, "tools/list", 2)
            assert receive(messages, 2)["error"]["code"] == -32002
            send(server, "initialize", 3, {"protocolVersion": "2025-11-25", "capabilities": {},
                                          "clientInfo": {"name": "verificador", "version": "1"}})
            initialized = receive(messages, 3)["result"]
            assert initialized["protocolVersion"] == "2025-11-25" and "tools" in initialized["capabilities"]
            send(server, "notifications/initialized")
            send(server, "tools/list", "lista")
            tools = receive(messages, "lista")["result"]["tools"]
            assert len(tools) == 1 and tools[0]["annotations"]["readOnlyHint"]
            output_schema = tools[0]["outputSchema"]
            tool = tools[0]["name"]

            up.write_text("CREATE TABLE changed(id int);\nSELECT * FROM changed;\n", encoding="utf-8")
            send(server, "tools/call", 4, {"name": tool, "arguments": {"path": "../private.sql"}})
            assert receive(messages, 4)["error"]["code"] == -32602
            send(server, "tools/call", 5, {"name": "apply_migration"})
            assert receive(messages, 5)["error"]["code"] == -32602
            send(server, "tools/call", 6, {"name": tool, "arguments": {}})
            result = receive(messages, 6)["result"]
            review = result["structuredContent"]
            assert review["artifactHash"] == known["artifactHash"]
            assert review["upStatements"] == 1 and review["verifyStatements"] == 1
            assert review["approvalVerified"] is False
            assert set(review) == set(output_schema["required"]) == set(output_schema["properties"])
            assert not output_schema["additionalProperties"]
            assert json.loads(result["content"][0]["text"]) == review
            assert "fixture-only-string" not in str(result) and str(fixture) not in str(result)

            server.stdin.write("{" + " " * 66_000 + "}\n")
            server.stdin.flush()
            assert receive(messages, None)["error"]["code"] == -32700
            server.stdin.write('{"jsonrpc":"2.0","id":20,"id":21,"method":"ping"}\n')
            server.stdin.write('{"jsonrpc":"2.0","id":22,"method":"ping","params":' + "[" * 40 + "0" + "]" * 40 + "}\n")
            server.stdin.flush()
            assert receive(messages, None)["error"]["code"] == -32700
            assert receive(messages, None)["error"]["code"] == -32700
            send(server, "ping", 7)
            assert receive(messages, 7)["result"] == {}
            server.stdin.close()
            assert server.wait(timeout=15) == 0
            assert messages.get(timeout=3) is None
            audit = []
            while (line := errors.get(timeout=3)) is not None:
                audit.append(json.loads(line))
            assert [line["outcome"] for line in audit] == ["REJECTED", "REJECTED", "REVIEWED"]
            assert str(fixture) not in str(audit) and "fixture-only-string" not in str(audit)
        finally:
            if server.poll() is None:
                server.kill()
                server.wait(timeout=10)

    outside = fixture / "sentinel.txt"
    outside.write_text("private", encoding="utf-8")
    link = fixture / "down.sql"
    try:
        link.symlink_to(outside)
    except OSError:
        print("Symbolic link fixture unavailable to the test account.")
    else:
        refused = subprocess.run([*command, "mcp", "migration-review", "H2", fixture], input="", timeout=15,
                                 capture_output=True, text=True, encoding="utf-8")
        assert refused.returncode != 0 and not refused.stdout and "sentinel" not in refused.stderr
    print("MCP: OK (stdio negotiation, migration-only scope, immutable snapshot, bounded frames and private audit)")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path, required=True)
    parser.add_argument("--h2-driver", type=Path, help="Also test approval generated by a real isolated H2 sandbox.")
    parser.add_argument("--java", help="Java 17 or newer. Defaults to the launcher beside javac.")
    args = parser.parse_args()
    compiler = shutil.which("javac")
    java_name = "java.exe" if os.name == "nt" else "java"
    java = args.java or (str(Path(compiler).parent / java_name) if compiler else shutil.which("java"))
    if not java:
        parser.error("Java 17 was not found. Provide the launcher with --java.")
    jar = args.jar.resolve(strict=True)
    with tempfile.TemporaryDirectory(prefix="adisdb-mcp-test-") as directory:
        fixture = Path(directory)
        verify(java, jar, fixture)
        if args.h2_driver:
            verify_approval(java, jar, args.h2_driver.resolve(strict=True), fixture)


if __name__ == "__main__":
    main()
