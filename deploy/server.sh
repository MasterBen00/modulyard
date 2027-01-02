#!/usr/bin/env bash
# Runs the app on a server. It needs only Docker and bash. Run it without words to see what it can do.
set -euo pipefail
cd "$(dirname "$0")/.."

ENV=deploy/server.env
slug=$(sed -n 's/^ *"slug": *"\([a-z0-9-]*\)".*/\1/p' modulyard.json | head -1)
name=$(sed -n 's/^ *"name": *"\([^"]*\)".*/\1/p' modulyard.json | head -1)
project="$slug-server"

stop() { echo "$*" >&2; exit 1; }
compose() { docker compose -p "$project" -f deploy/compose.yaml --env-file "$ENV" "$@"; }
setting() { sed -n "s/^$1=//p" "$ENV" | tail -1 | tr -d '\r'; }
# Which images to use may stand in the settings file, so that nobody has to think of it each time.
if [ -f "$ENV" ]; then
  VERSION=${VERSION:-$(setting VERSION)}
  IMAGES=${IMAGES:-$(setting IMAGES)}
fi
export IMAGES=${IMAGES:-$slug-server}
if [ -n "${VERSION:-}" ]; then export VERSION; else unset VERSION; fi
ready() { [ -f "$ENV" ] || stop "Run this first: deploy/server.sh setup app.example.com"; }
sql() { compose exec -T db psql -q -U postgres -v ON_ERROR_STOP=1 -c "$1"; }
# Works on the files while nothing else is installed on the server.
in_files() { compose run --rm --no-deps -T --entrypoint bash -v "${project}_files-data:/files" "$@"; }

setup() {
  local host=${1:-}
  [[ "$host" =~ ^[a-z0-9]([a-z0-9.-]*[a-z0-9])?$ ]] || stop "Say under which name people open it: deploy/server.sh setup app.example.com"
  [ ! -f "$ENV" ] || stop "$ENV is there already. Change it with an editor, then run: deploy/server.sh start"
  local line key bytes memory
  # In megabytes, and nothing on a computer that does not say.
  memory=$(awk '/^MemTotal:/ { print int($2 / 1024) }' "${MEMINFO:-/proc/meminfo}" 2> /dev/null || true)
  (umask 077; : > "$ENV")
  while IFS= read -r line || [ -n "$line" ]; do
    line=${line%$'\r'}
    key=${line%%=*}
    case "$key" in
      POSTGRES_PASSWORD | MODULYARD_OWNER_PASSWORD | MODULYARD_APP_PASSWORD | FILES_ACCESS_KEY | FILES_SECRET_KEY | MODULYARD_SECRET_KEY)
        bytes=18; [ "$key" != MODULYARD_SECRET_KEY ] || bytes=32
        line="$key=$(od -An -N$bytes -tx1 /dev/urandom | tr -d ' \n')" ;;
      WEB_URL | SITE_HOSTS | MAIL_FROM) line=${line//<address>/$host}; line=${line//<name>/$name} ;;
    esac
    # A server of 2 GB. Measured with 20 people at work and PDFs at the same time.
    if [ "${memory:-9999}" -lt 3000 ]; then
      case "$key" in BACKEND_MEMORY) line="$key=900m" ;; HEAP_PERCENT) line="$key=45" ;; DB_CONNECTIONS) line="$key=6" ;; PDFS_AT_ONCE) line="$key=1" ;; esac
    fi
    printf '%s\n' "$line" >> "$ENV"
  done < deploy/server.env.example
  echo "Made $ENV. Put your mail service in it (SMTP_HOST and what is below it), then run: deploy/server.sh start"
}

is_demo() { [ "$(setting DEMO)" = true ]; }

# A public server where anybody tries the sample companies. It sends no mail and has no accounts of its own.
demo() {
  setup "$@" > /dev/null
  sed -i -e 's/^SIGN_UP_OPEN=.*/SIGN_UP_OPEN=false/' -e 's/^SMTP_HOST=.*/SMTP_HOST=no-mail.invalid/' "$ENV"
  printf '\n# Everybody may come in without a password. Never put a real company on this server.\nDEMO=true\nROBOTS=noindex\nSAMPLE_PASSWORD=%s\n' "$(od -An -N18 -tx1 /dev/urandom | tr -d ' \n')" >> "$ENV"
  echo "Made $ENV for a demo. Now run: deploy/server.sh start"
}

samples() { compose run --rm --no-deps -T backend sample-data; }

demo_reset() {
  ready
  is_demo || stop "This server is no demo, so nothing was deleted."
  [ "${1:-}" = --yes ] || stop "This deletes everything visitors did. To go ahead, add --yes"
  compose stop gate web backend files
  compose up -d --wait db
  sql 'DROP DATABASE IF EXISTS modulyard WITH (FORCE)'
  sql 'CREATE DATABASE modulyard OWNER modulyard_owner'
  sql 'REVOKE ALL ON DATABASE modulyard FROM PUBLIC'
  sql 'GRANT CONNECT ON DATABASE modulyard TO modulyard_app'
  in_files db -c 'find /files -mindepth 1 -delete'
  compose up -d --wait backend
  samples
  compose up -d --wait
  echo "The demo is as new: $(setting WEB_URL)"
}

start() {
  ready
  [ -n "$(setting SMTP_HOST)" ] || stop "Put your mail service in $ENV first. Without mail nobody can confirm an account or get a new password."
  # Images that were carried here or come from a registry are used as they are.
  # Docker stops at the first hiccup of the line, so these try again. What goes wrong in the end is told below.
  for wait in 5 15 30; do compose pull -q --ignore-buildable --policy missing && break; sleep $wait; done
  if [ -z "${VERSION:-}" ]; then compose build; fi
  compose up -d --wait --remove-orphans
  if is_demo; then samples; fi
  echo "$name runs at $(setting WEB_URL)"
}

backup() {
  ready
  local tidy=no folder=""
  for word in "$@"; do if [ "$word" = --tidy ]; then tidy=yes; else folder=$word; fi; done
  folder=${folder:-deploy/backups/$(date -u +%Y-%m-%dT%H-%M-%S)}
  [ ! -e "$folder/database.dump" ] || stop "$folder already holds a backup. Choose another folder."
  # A backup holds everything of every company, so only its maker may read it, also in a folder that others can open.
  local mask; mask=$(umask); umask 077
  mkdir -p "$folder"
  # Half a backup must not look like one.
  trap "rm -f '$folder/database.part' '$folder/files.part'; rmdir '$folder' 2> /dev/null || true" EXIT
  # The database first: a file added in between is then only an extra, never a missing one.
  compose exec -T db pg_dump -U postgres -Fc modulyard > "$folder/database.part"
  # A backup that cannot be read is no backup.
  compose exec -T db pg_restore --list < "$folder/database.part" > /dev/null || stop "The backup of the database cannot be read. Is the disk full?"
  in_files db -c 'tar -C /files -czf - .' > "$folder/files.part"
  gzip -t "$folder/files.part" || stop "The backup of the files cannot be read. Is the disk full?"
  mv "$folder/files.part" "$folder/files.tar.gz"
  mv "$folder/database.part" "$folder/database.dump"
  printf '{ "app": "%s", "name": "%s", "made": "%s" }\n' "$slug" "$name" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "$folder/backup.json"
  trap - EXIT
  umask "$mask"
  if [ "$tidy" = yes ]; then
    local days; days=$(setting KEEP_BACKUP_DAYS)
    # Only folders with the name this script gives them.
    find deploy/backups -mindepth 1 -maxdepth 1 -type d -name '20[0-9][0-9]-[0-1][0-9]-[0-3][0-9]T[0-2][0-9]-[0-5][0-9]-[0-5][0-9]' -mtime "+${days:-14}" -exec rm -rf {} +
  fi
  echo "Saved in $folder. Copy it to another place, and keep a copy of $ENV too: without it, stored passwords in the backup cannot be read."
}

restore() {
  ready
  local folder=${1:-}
  [ -f "$folder/database.dump" ] && [ -f "$folder/files.tar.gz" ] || stop "Say which backup: deploy/server.sh restore deploy/backups/<folder> --yes"
  grep -Eq "\"app\": *\"$slug\"" "$folder/backup.json" || stop "This backup is not of $name."
  [ "${2:-}" = --yes ] || stop "This replaces everything in $name with that backup. To go ahead, add --yes"
  gzip -t "$folder/files.tar.gz" || stop "The files in this backup cannot be read."
  compose up -d --wait db
  # Fill a new database first. The old one is only replaced once that worked, and people can go on until then.
  sql 'DROP DATABASE IF EXISTS modulyard_restored'
  sql 'CREATE DATABASE modulyard_restored OWNER modulyard_owner'
  compose exec -T db pg_restore -U postgres --exit-on-error -d modulyard_restored < "$folder/database.dump"
  sql 'REVOKE ALL ON DATABASE modulyard_restored FROM PUBLIC'
  sql 'GRANT CONNECT ON DATABASE modulyard_restored TO modulyard_app'
  compose stop gate web backend files
  sql 'DROP DATABASE modulyard WITH (FORCE)'
  sql 'ALTER DATABASE modulyard_restored RENAME TO modulyard'
  in_files db -c 'find /files -mindepth 1 -delete && tar -C /files -xzf -' < "$folder/files.tar.gz"
  compose up -d --wait
  echo "The backup is back. $name runs at $(setting WEB_URL)"
}

update() {
  ready
  # On a new server there is nothing to save yet.
  if docker volume inspect "${project}_db-data" > /dev/null 2>&1; then
    compose up -d --wait db
    backup
  fi
  start
  docker image prune -f > /dev/null
}

# For a server that is too small to build on.
carry() {
  local to=${1:-}
  [ -n "$to" ] || stop "Say where: deploy/server.sh carry person@server"
  docker build -t "$IMAGES-backend:carried" --build-arg "TEXT_LANGUAGES=${TEXT_LANGUAGES:-}" backend
  docker build -t "$IMAGES-web:carried" web
  docker save "$IMAGES-backend:carried" "$IMAGES-web:carried" | gzip -1 | ssh "$to" 'gunzip | docker load'
  echo "The server has it. Put the line VERSION=carried in deploy/server.env there, once. Then run on the server, in the folder of the app: deploy/server.sh update"
}

case "${1:-}" in
  setup | start | backup | restore | update | carry | demo) "$@" ;;
  demo-reset) shift; demo_reset "$@" ;;
  status) ready; compose ps ;;
  logs) ready; shift; compose logs --tail 200 -f "$@" ;;
  stop) ready; compose down ;;
  *) cat <<'HELP'
deploy/server.sh setup <name>          Make deploy/server.env, for example: setup app.example.com
deploy/server.sh start                 Build and start, also after changing server.env
deploy/server.sh update                Save a backup, then build and start the new version
deploy/server.sh backup [--tidy]       Save the database and files. --tidy deletes old backups
deploy/server.sh restore <folder> --yes  Put a backup back
deploy/server.sh carry <person@server> Build on this computer and send the result to the server
deploy/server.sh demo <name>           Make deploy/server.env for a public demo with sample companies
deploy/server.sh demo-reset --yes      Put the demo back as it was at first
deploy/server.sh status                Show what runs
deploy/server.sh logs [backend]        Show what it writes
deploy/server.sh stop                  Stop it and keep the data
HELP
  ;;
esac
