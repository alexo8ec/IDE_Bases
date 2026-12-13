#!/usr/bin/env bash
set -euo pipefail

java_exe=${1:?Indica el ejecutable Java}
classpath=${2:?Indica la ruta de clases de la prueba y el JAR}
tls_mode=${3:-}
fixture=$(mktemp -d /tmp/adisdb-redis-qa.XXXXXXXX)
redis_pid=
cleanup() {
    if [[ -n "$redis_pid" ]]; then
        kill "$redis_pid" 2>/dev/null || true
        wait "$redis_pid" 2>/dev/null || true
    fi
    python3 - "$fixture" <<'PY'
import pathlib, shutil, sys
path = pathlib.Path(sys.argv[1]).resolve()
if path.parent == pathlib.Path("/tmp") and path.name.startswith("adisdb-redis-qa."):
    shutil.rmtree(path)
PY
}
trap cleanup EXIT
port=$(python3 - <<'PY'
import socket
with socket.socket() as listener:
    listener.bind(("127.0.0.1", 0))
    print(listener.getsockname()[1])
PY
)
export ADISDB_REDIS_QA_SECRET
ADISDB_REDIS_QA_SECRET=$(python3 -c 'import secrets; print(secrets.token_hex(16))')
umask 077
cat > "$fixture/server.conf" <<EOF
bind 127.0.0.1
port $port
dir $fixture
save ""
appendonly no
requirepass $ADISDB_REDIS_QA_SECRET
EOF
if [[ "$tls_mode" == "--tls" ]]; then
    export ADISDB_REDIS_QA_TLS="$fixture/tls"
    python3 "$(dirname "$0")/../../tools/nosql_tls_fixture.py" "$ADISDB_REDIS_QA_TLS"
    cat >> "$fixture/server.conf" <<EOF
port 0
tls-port $port
tls-cert-file $ADISDB_REDIS_QA_TLS/server.crt
tls-key-file $ADISDB_REDIS_QA_TLS/server.key
tls-ca-cert-file $ADISDB_REDIS_QA_TLS/trusted.pem
tls-auth-clients no
EOF
fi
redis-server --version
redis-server "$fixture/server.conf" > "$fixture/server.log" 2>&1 &
redis_pid=$!
for attempt in {1..60}; do
    if grep -q 'Ready to accept connections' "$fixture/server.log"; then
        "$java_exe" -cp "$classpath" com.nexodb.db.NativeRedisExplorerTest "$port"
        exit
    fi
    kill -0 "$redis_pid"
    sleep .1
done
exit 1
