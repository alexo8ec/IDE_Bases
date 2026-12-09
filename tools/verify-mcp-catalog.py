"""Verify PostgreSQL MCP catalog review in the disposable TLS fixture."""
import argparse
import asyncio
import json
import os
from pathlib import Path
import runpy
import site
import subprocess
import sys
from tempfile import TemporaryFile


TOOL = "list_catalog_relations"
EXPECTED = {
    "engine": "POSTGRESQL",
    "relations": [
        {"schema": "mcp_allowed", "name": "event_ids", "kind": "VIEW", "columns": ["id"]},
        {"schema": "mcp_allowed", "name": "events", "kind": "TABLE", "columns": ["id"]},
    ],
}


def verify_payload(payload):
    assert payload == EXPECTED, "Catalog response exceeded the permitted shape or scope"


def assert_private(text, env, config):
    for marker in ("row-secret-marker", "hidden-default-marker", "private_relation", "private_column",
                   "outside_relation", "mcp_denied", "mcp_reader", "mcp_writer", config.parent.name,
                   env["ADISDB_MCP_POSTGRES_PASSWORD"], env["ADISDB_NATIVE_QA_PASSWORD"]):
        assert marker not in text, "MCP response or audit contains a private fixture value"


def raw_client(command, env, config):
    transport = runpy.run_path(str(Path(__file__).with_name("verify-mcp-migration.py")))
    send, receive, reader = (transport[name] for name in ("send", "receive", "start_reader"))
    with subprocess.Popen([*command, config], env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                          stderr=subprocess.PIPE, text=True, encoding="utf-8") as process:
        messages = reader(process.stdout)
        errors = reader(process.stderr)
        try:
            send(process, "initialize", 1, {"protocolVersion": "2025-11-25", "capabilities": {},
                                           "clientInfo": {"name": "Raw fixture", "version": "1"}})
            assert receive(messages, 1)["result"]["protocolVersion"] == "2025-11-25"
            send(process, "notifications/initialized")
            send(process, "tools/list", 2)
            tool, = receive(messages, 2)["result"]["tools"]
            assert tool["name"] == TOOL and tool["annotations"]["readOnlyHint"]
            for key, options in enumerate((
                {"name": "execute_sql", "arguments": {"sql": "DELETE FROM mcp_allowed.events"}},
                {"name": TOOL, "arguments": {"schema": "mcp_outside"}},
                {"name": TOOL, "arguments": {"profile": "other-profile", "database": "template1"}},
            ), start=3):
                send(process, "tools/call", key, options)
                assert receive(messages, key)["error"]["code"] == -32602
            send(process, "tools/call", 6, {"name": TOOL, "arguments": {}})
            response = receive(messages, 6)["result"]
            assert not response["isError"]
            verify_payload(response["structuredContent"])
            assert json.loads(response["content"][0]["text"]) == EXPECTED
            assert_private(json.dumps(response), env, config)
            process.stdin.close()
            assert process.wait(timeout=10) == 0
            audit = []
            while (line := errors.get(timeout=10)) is not None:
                audit.append(line)
            events = [json.loads(line) for line in audit if line.lstrip().startswith("{")]
            assert [event["outcome"] for event in events] == ["REJECTED", "REJECTED", "REJECTED", "REVIEWED"]
            assert_private("".join(audit), env, config)
        finally:
            if process.poll() is None:
                process.kill()
    print("MCP catalog stdio: OK (allowlisted schema, column grants, no rows, other profiles and writes rejected)")


async def sdk_client(command, env, config):
    import anyio
    from mcp import ClientSession, StdioServerParameters
    from mcp.client.stdio import stdio_client
    from mcp.shared.exceptions import McpError

    options = StdioServerParameters(command=command[0], args=[str(arg) for arg in (*command[1:], config)], env=env)
    with TemporaryFile(mode="w+", encoding="utf-8") as audit:
        with anyio.fail_after(25):
            async with stdio_client(options, errlog=audit) as (incoming, outgoing):
                async with ClientSession(incoming, outgoing) as session:
                    await session.initialize()
                    result = await session.list_tools()
                    assert len(result.tools) == 1 and result.tools[0].name == TOOL
                    answer = await session.call_tool(TOOL, {})
                    assert not answer.isError
                    verify_payload(answer.structuredContent)
                    assert_private(answer.model_dump_json(), env, config)
                    try:
                        rejected = await session.call_tool(TOOL, {"profile": "elsewhere"})
                        assert rejected.isError
                    except McpError as failure:
                        assert failure.error.code == -32602
        audit.seek(0)
        assert_private(audit.read(), env, config)
    print("MCP official Python SDK: OK (initialize, list, scoped catalog call and rejected profile change)")


def failure(command, env, config, reason):
    result = subprocess.run([*command, config], env=env, input="", text=True, encoding="utf-8",
                            capture_output=True, timeout=18)
    assert result.returncode == 1 and not result.stdout, f"Expected startup rejection: {reason}"
    audit = [line for line in result.stderr.splitlines() if not line.startswith("NOTE: Picked up JDK_JAVA_OPTIONS:")]
    assert len(audit) == 1, "Driver diagnostics escaped the catalog review audit"
    assert json.loads(audit[0]) == {"operation": "catalog-review", "outcome": reason}, f"Wrong startup rejection: {reason}"
    assert_private(result.stderr, env, config)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("java", type=Path)
    parser.add_argument("jar", type=Path)
    parser.add_argument("fixture", type=Path)
    parser.add_argument("port", type=int)
    parser.add_argument("driver", type=Path)
    parser.add_argument("--sdk-dir", type=Path)
    args = parser.parse_args()
    fixture = args.fixture.resolve(strict=True)
    if not fixture.name.startswith("adisdb-pg128-") or not (fixture / "data/PG_VERSION").is_file():
        parser.error("Expected the disposable PostgreSQL fixture")
    env = dict(os.environ, ADISDB_MCP_POSTGRES_DRIVER=str(args.driver.resolve(strict=True)))
    command = [str(args.java), "-jar", str(args.jar), "--cli", "mcp", "catalog-review"]
    profile = dict(host="localhost", port=args.port, database="postgres", role="mcp_reader",
                   tlsRootCertificate=str(fixture / "server.crt"), schemas=["mcp_allowed"])
    config = fixture / "mcp-profile.json"
    config.write_text(json.dumps(profile), encoding="utf-8")
    raw_client(command, env, config)
    for changes, reason in (
        ({"role": "mcp_writer"}, "WRITE_PRIVILEGES"),
        ({"role": "mcp_column_writer"}, "WRITE_PRIVILEGES"),
        ({"role": "qa"}, "WRITE_PRIVILEGES"),
        ({"schemas": ["mcp_denied"]}, "SCOPE_REJECTED"),
        ({"schemas": ["pg_catalog"]}, "INVALID_PROFILE"),
        ({"schemas": ["mcp_bulk"]}, "RESULT_LIMIT"),
        ({"host": "127.0.0.1"}, "START_OR_IO_FAILED"),
        ({"password": "unexpected-inline-credential"}, "INVALID_PROFILE"),
    ):
        config.write_text(json.dumps(profile | changes), encoding="utf-8")
        credentials = dict(env)
        if changes.get("role") == "qa":
            credentials["ADISDB_MCP_POSTGRES_PASSWORD"] = env["ADISDB_NATIVE_QA_PASSWORD"]
        failure(command, credentials, config, reason)
    config.write_text(json.dumps(profile), encoding="utf-8")
    if args.sdk_dir is not None:
        site.addsitedir(str(args.sdk_dir))
        asyncio.run(sdk_client(command, env, config))
    print("MCP profile checks: OK (role grants, TLS identity, result bounds and private configuration)")


if __name__ == "__main__":
    main()
