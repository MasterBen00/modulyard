#!/bin/bash
# Runs in the service "db-copy". The first time it copies the whole main database, then it follows it.
set -euo pipefail
if [ ! -s "$PGDATA/PG_VERSION" ]; then
  mkdir -p "$PGDATA" && chown -R postgres "$(dirname "$PGDATA")" && chmod 700 "$PGDATA"
  export PGPASSWORD="$MODULYARD_COPY_PASSWORD"
  gosu postgres pg_basebackup -h db -U modulyard_copy -D "$PGDATA" -X stream -R
fi
# A long report may hold back the newest changes for two minutes before it is stopped.
exec gosu postgres postgres -c hot_standby=on -c max_standby_streaming_delay=120s
