#!/usr/bin/env bash
# Intended for the isolated Debian fixture with the pinned SQL Server OCI disk.
set -euo pipefail
[ "$(findmnt -no SOURCE /)" = /dev/vda1 ]
shared=/mnt/adisdb
instance=adisdb-sqlserver-promotion-qa
profile=$(mktemp -d /tmp/adisdb-sqlserver-promotion-XXXXXXXX)
cleanup() {
    local status=$?
    if podman container exists "$instance"; then
        if [ "$status" -ne 0 ]; then podman logs --tail 35 "$instance"; fi
        podman rm --force "$instance" >/dev/null || true
    fi
    if [ "$status" -ne 0 ]; then printf '\nADISDB_LINUX_QA_FAILED\n'; fi
}
trap cleanup EXIT
(cd "$shared" && sha256sum --check checksums.txt)
mkdir -p /mnt/sqlserver
mount -o ro /dev/sr0 /mnt/sqlserver
image=$(python3 -c 'import json; print(json.load(open("/mnt/sqlserver/index.json"))["manifests"][0]["digest"].split(":")[1])')
config=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["config"]["digest"])' "/mnt/sqlserver/blobs/sha256/$image")
if ! podman image exists "$config"; then timeout 600 podman pull oci:/mnt/sqlserver; fi
[ "$(podman image inspect --format '{{.Digest}}' "$config")" = "sha256:$image" ]
echo "SQL Server image sha256:$image"

tls="$profile/tls"
mkdir -m 755 "$tls"
openssl req -x509 -newkey rsa:2048 -nodes -days 2 -subj /CN=AdisDB-Test-CA \
    -keyout "$profile/ca.key" -out "$profile/ca.pem" >/dev/null 2>&1
openssl req -new -newkey rsa:2048 -nodes -subj /CN=localhost \
    -keyout "$tls/server.key" -out "$profile/server.csr" >/dev/null 2>&1
printf 'subjectAltName=DNS:localhost\nextendedKeyUsage=serverAuth\n' > "$profile/server-ext"
openssl x509 -req -in "$profile/server.csr" -CA "$profile/ca.pem" -CAkey "$profile/ca.key" \
    -CAcreateserial -days 2 -extfile "$profile/server-ext" -out "$tls/server.pem" >/dev/null 2>&1
openssl req -x509 -newkey rsa:2048 -nodes -days 2 -subj /CN=AdisDB-Untrusted-CA \
    -keyout "$profile/wrong.key" -out "$profile/wrong.pem" >/dev/null 2>&1
chmod 640 "$tls/server.key"
chown 10001:0 "$tls/server.key"
cat > "$tls/mssql.conf" <<'CONF'
[network]
tlscert = /qa-tls/server.pem
tlskey = /qa-tls/server.key
tlsprotocols = 1.2
forceencryption = 1
CONF

random_password() { printf 'QA1%s' "$(tr -d '-' < /proc/sys/kernel/random/uuid)"; }
export MSSQL_SA_PASSWORD=$(random_password)
export SQLCMDPASSWORD="$MSSQL_SA_PASSWORD"
export ADISDB_PROMOTION_PASSWORD=$(random_password)
marker=$(tr -d '-' < /proc/sys/kernel/random/uuid)
port=31434
podman run --replace --detach --name "$instance" --publish "127.0.0.1:$port:1433" --env ACCEPT_EULA=Y \
    --env MSSQL_PID=Developer --env MSSQL_MEMORY_LIMIT_MB=2048 --env MSSQL_SA_PASSWORD \
    -v "$tls:/qa-tls:ro" -v "$tls/mssql.conf:/var/opt/mssql/mssql.conf:ro" "$config" >/dev/null
run_sql() { podman exec -i -e SQLCMDPASSWORD "$instance" /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -C -b -l 5 "$@"; }
for n in $(seq 1 80); do
    if run_sql -Q 'SELECT 1' </dev/null >/dev/null 2>&1; then break; fi
    if [ "$n" -eq 80 ]; then echo 'SQL Server fixture did not start'; exit 1; fi
    sleep 4
done
run_sql <<SQL
CREATE TABLE dbo.adisdb_checkpoint_marker(token CHAR(32) NOT NULL);
INSERT INTO dbo.adisdb_checkpoint_marker VALUES('$marker');
CREATE LOGIN writer_tls WITH PASSWORD='$ADISDB_PROMOTION_PASSWORD', CHECK_POLICY=OFF;
CREATE DATABASE adisdb_tls_sandbox;
CREATE DATABASE adisdb_tls_staging;
GO
USE adisdb_tls_sandbox;
CREATE TABLE dbo.environment_marker(allowed INT NOT NULL);
INSERT INTO dbo.environment_marker VALUES (1);
GO
USE adisdb_tls_staging;
GO
CREATE SCHEMA sales;
GO
CREATE USER writer_tls FOR LOGIN writer_tls WITH DEFAULT_SCHEMA=sales;
GRANT CREATE TABLE TO writer_tls;
GRANT ALTER, SELECT, INSERT ON SCHEMA::sales TO writer_tls;
CREATE TABLE sales.environment_marker(allowed INT NOT NULL);
INSERT INTO sales.environment_marker VALUES (1);
GO
SQL

mkdir -p "$profile/app/drivers"
cp "$shared/app-tested.jar" "$profile/app/nexodb-studio.jar"
cp "$shared/mssql-jdbc.jar" "$profile/app/drivers/mssql-jdbc-13.2.1.jar"
ln -s /opt/nexodb-studio/app/lib "$profile/app/lib"
java=/opt/nexodb-studio/runtime/bin/java
classpath="$shared/tests.jar:$profile/app/nexodb-studio.jar:$profile/app/lib/*"
HOME="$profile" XDG_CONFIG_HOME="$profile" timeout --kill-after=10s 240s "$java" -Djava.awt.headless=true \
    -cp "$classpath" com.nexodb.db.NativeSqlServerPromotionTlsTest "$port" "$marker" "$profile" \
    "$profile/app/drivers/mssql-jdbc-13.2.1.jar" "$profile/app/nexodb-studio.jar" \
    "$shared/run-migration-promotion.py" "$(cat "$shared/revision.txt")"
printf '\nADISDB_LINUX_QA_PASSED\n'
