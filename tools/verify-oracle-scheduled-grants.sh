#!/usr/bin/env bash
set -euo pipefail

# Runs inside the offline Debian fixture with a reviewed local Oracle image.
[ "$(findmnt -no SOURCE /)" = /dev/vda1 ]
shared=/mnt/adisdb
instance=adisdb-oracle-scheduled-grants-qa
created=0
cleanup() {
    local status=$?
    if (( created )); then
        if (( status )); then podman logs --tail 20 "$instance"; fi
        podman rm --force "$instance" >/dev/null || true
    fi
    if (( status )); then printf '\nADISDB_LINUX_QA_FAILED\n'; fi
}
trap cleanup EXIT

image=sha256:21da29a3d505d2d3bb99b478632b14bf297024b687a501ee6ba37ac2e1d04f1a
[ "$(podman image inspect --format '{{.Digest}}' "$image")" = sha256:68da94daa0243ff60bb8d595f3152bf8c8c228a95579680196f55c6482137e65 ]
(cd "$shared" && sha256sum --check checksums.txt)
random_password() { printf 'QA1%s' "$(tr -d '-' < /proc/sys/kernel/random/uuid)"; }
export ORACLE_PASSWORD=$(random_password)
export ADISDB_ORA_ORIGIN_PASSWORD=$(random_password)
export ADISDB_ORA_READER_PASSWORD=$(random_password)
export ADISDB_ORA_TARGET_PASSWORD=$(random_password)
export ADISDB_ORA_WRITER_PASSWORD=$(random_password)
export ADISDB_ORA_CREATOR_PASSWORD=$(random_password)
export ADISDB_ORA_NO_QUOTA_PASSWORD=$(random_password)
export ADISDB_ORA_CROSS_ADMIN_PASSWORD=$(random_password)
marker=$(tr -d '-' < /proc/sys/kernel/random/uuid)
port=31521
podman run --pull=never --detach --name "$instance" --publish "127.0.0.1:$port:1521" \
    --shm-size 1g --env ORACLE_PASSWORD "$image" >/dev/null
created=1
for attempt in $(seq 1 90); do
    if timeout 8s podman exec "$instance" healthcheck.sh >/dev/null 2>&1; then break; fi
    if (( attempt == 90 )); then echo 'Oracle fixture did not start'; exit 1; fi
    if (( attempt % 6 == 0 )); then podman logs --tail 12 "$instance"; fi
    sleep 5
done

podman exec -i "$instance" sqlplus -s / as sysdba <<SQL
whenever sqlerror exit failure rollback
alter session set container=FREEPDB1;
create user ADISDB_ORA_ORIGIN identified by "$ADISDB_ORA_ORIGIN_PASSWORD" quota 24M on users;
create user ADISDB_ORA_TARGET identified by "$ADISDB_ORA_TARGET_PASSWORD" quota 24M on users;
create user ADISDB_ORA_READER identified by "$ADISDB_ORA_READER_PASSWORD";
create user ADISDB_ORA_WRITER identified by "$ADISDB_ORA_WRITER_PASSWORD";
create user ADISDB_ORA_CREATOR identified by "$ADISDB_ORA_CREATOR_PASSWORD" quota 24M on users;
create user ADISDB_ORA_NO_QUOTA identified by "$ADISDB_ORA_NO_QUOTA_PASSWORD";
create role ADISDB_ORA_READ_ROLE;
grant ADISDB_ORA_READ_ROLE to ADISDB_ORA_READER;
grant create session to ADISDB_ORA_ORIGIN, ADISDB_ORA_TARGET, ADISDB_ORA_READER, ADISDB_ORA_WRITER, ADISDB_ORA_CREATOR, ADISDB_ORA_NO_QUOTA;
grant create table to ADISDB_ORA_ORIGIN with admin option;
grant create table to ADISDB_ORA_TARGET, ADISDB_ORA_CREATOR, ADISDB_ORA_NO_QUOTA;
create table ADISDB_ORA_ORIGIN.ADISDB_FIXTURE_MARKER(token varchar2(32) not null);
create table ADISDB_ORA_TARGET.ADISDB_FIXTURE_MARKER(token varchar2(32) not null);
insert into ADISDB_ORA_ORIGIN.ADISDB_FIXTURE_MARKER values ('$marker');
insert into ADISDB_ORA_TARGET.ADISDB_FIXTURE_MARKER values ('$marker');
commit;
select banner_full from v\$version;
exit
SQL

if [[ "${3:-all}" == cross* ]]; then
    podman exec -i "$instance" sqlplus -s / as sysdba <<SQL
whenever sqlerror exit failure rollback
alter session set container=FREEPDB1;
create user ADISDB_ORA_CROSS_ADMIN identified by "$ADISDB_ORA_CROSS_ADMIN_PASSWORD";
grant create session, grant any privilege, alter user to ADISDB_ORA_CROSS_ADMIN;
create role ADISDB_ORA_QUOTA_ROLE;
create role ADISDB_ORA_CROSS_ROLE;
grant select on SYS.DBA_USERS to ADISDB_ORA_QUOTA_ROLE;
grant select on SYS.DBA_TS_QUOTAS to ADISDB_ORA_QUOTA_ROLE;
grant select on SYS.DBA_SYS_PRIVS to ADISDB_ORA_QUOTA_ROLE;
grant ADISDB_ORA_QUOTA_ROLE, ADISDB_ORA_CROSS_ROLE to ADISDB_ORA_WRITER;
exit
SQL
fi

profile=$(mktemp -d /tmp/adisdb-oracle-grants-XXXXXX)
HOME="$profile" XDG_CONFIG_HOME="$profile" timeout --kill-after=15s 420s /opt/nexodb-studio/runtime/bin/java \
    -Djava.awt.headless=true -Dfile.encoding=UTF-8 -Djava.util.prefs.userRoot="$profile" -Xmx192m -XX:ActiveProcessorCount=2 \
    -cp "$shared/tests.jar:$shared/app-tested.jar:/opt/nexodb-studio/app/lib/*" \
    com.nexodb.db.NativeOracleScheduledGrantsTest "$port" "$marker" "$shared/ojdbc11.jar" "$profile" "${3:-all}"
printf '\nADISDB_LINUX_QA_PASSED\n'
