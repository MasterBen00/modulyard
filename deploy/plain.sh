#!/usr/bin/env bash
# Runs the app on a server without Docker. It needs Debian 13. Run it without words to see what it can do.
set -euo pipefail
cd "$(dirname "$0")/.."
umask 022

ENV=deploy/server.env
slug=$(sed -n 's/^ *"slug": *"\([a-z0-9-]*\)".*/\1/p' modulyard.json | head -1)
name=$(sed -n 's/^ *"name": *"\([^"]*\)".*/\1/p' modulyard.json | head -1)
home=/opt/$slug
data=/var/lib/$slug
settings=/etc/$slug
RUSTFS=1.1.0

stop() { echo "$*" >&2; exit 1; }
setting() { sed -n "s/^$1=//p" "$ENV" | tail -1 | tr -d '\r'; }
ready() { [ -f "$ENV" ] || stop "Run this first: sudo bash deploy/plain.sh setup app.example.com"; }
root() { [ "$(id -u)" = 0 ] || stop "Put sudo in front: sudo bash deploy/plain.sh $*"; }
as_postgres() { (cd / && runuser -u postgres -- "$@"); }
sql() { as_postgres psql -q -v ON_ERROR_STOP=1 -c "$1"; }
# One line of a settings file, written so that systemd reads back exactly what was given.
line() { printf '%s="%s"\n' "$1" "$(printf '%s' "$2" | sed 's/[\\"]/\\&/g')"; }

programs() {
  local languages; languages=$(for l in $(setting TEXT_LANGUAGES); do echo "tesseract-ocr-$l"; done)
  export DEBIAN_FRONTEND=noninteractive
  apt-get update -q
  apt-get install -yq --no-install-recommends ca-certificates curl unzip xz-utils postgresql-common openjdk-25-jdk-headless caddy chromium fonts-noto-core \
    libreoffice-writer-nogui libreoffice-calc-nogui libreoffice-impress-nogui tesseract-ocr $languages
  # Debian 13 has PostgreSQL 17. The app is made and tested with 18, which comes from the makers of PostgreSQL.
  [ -x /usr/lib/postgresql/18/bin/postgres ] || { /usr/share/postgresql-common/pgdg/apt.postgresql.org.sh -y; apt-get install -yq postgresql-18; }
  local work; work=$(mktemp -d)
  if ! /opt/node24/bin/node --version > /dev/null 2>&1; then
    local cpu=x64; [ "$(uname -m)" = x86_64 ] || cpu=arm64
    local from=https://nodejs.org/dist/latest-v24.x
    curl -fsS "$from/SHASUMS256.txt" | grep "linux-$cpu.tar.xz" > "$work/sums"
    local file; file=$(awk '{print $2}' "$work/sums")
    curl -fsS -o "$work/$file" "$from/$file"
    (cd "$work" && sha256sum -c --quiet sums)
    mkdir -p /opt/node24 && tar -C /opt/node24 --strip-components 1 -xJf "$work/$file"
  fi
  if [ ! -x "$home/rustfs-$RUSTFS" ]; then
    local sum=13774255d281bd54e0b8d44c63dc9e6923b64fe347eedfd23a2177733a108018
    [ "$(uname -m)" = x86_64 ] || sum=5677ac0ffcfbdf25a43242194afbe9d0f5f36a3f9d834deb75f3571b60cde1c5
    curl -fsSL -o "$work/rustfs.zip" "https://github.com/rustfs/rustfs/releases/download/$RUSTFS/rustfs-linux-$(uname -m)-musl-v$RUSTFS.zip"
    echo "$sum  $work/rustfs.zip" | sha256sum -c --quiet
    unzip -qo "$work/rustfs.zip" -d "$work/rustfs"
    mkdir -p "$home"
    install -m 755 "$(find "$work/rustfs" -type f -name rustfs | head -1)" "$home/rustfs-$RUSTFS"
  fi
  rm -r "$work"
}

setup() {
  root setup
  . /etc/os-release
  [ "$ID $VERSION_ID" = "debian 13" ] || stop "This needs Debian 13. This server has $PRETTY_NAME."
  # The same settings file as with Docker, with new passwords in it.
  bash deploy/server.sh setup "$@" > /dev/null
  echo "Made $ENV. Put your mail service in it (SMTP_HOST and what is below it), then run: sudo bash deploy/plain.sh start"
}

place() {
  systemctl enable -q --now postgresql
  id "$slug" > /dev/null 2>&1 || useradd --system --home-dir "$data" --shell /usr/sbin/nologin "$slug"
  install -d -m 700 -o "$slug" -g "$slug" "$data" "$data/files"
  install -d -m 700 "$settings"
  if [ "$(as_postgres psql -Atc "SELECT count(*) FROM pg_database WHERE datname = 'modulyard'")" = 0 ]; then
    POSTGRES_USER=postgres MODULYARD_OWNER_PASSWORD=$(setting MODULYARD_OWNER_PASSWORD) MODULYARD_APP_PASSWORD=$(setting MODULYARD_APP_PASSWORD) as_postgres bash -s < docker/db/init.sh
  fi

  local key db files heap
  db=$(setting DB_URL); files=$(setting FILES_URL)
  (umask 077
  {
    line SERVER_ADDRESS 127.0.0.1
    heap=$(setting HEAP_PERCENT)
    line JAVA_TOOL_OPTIONS "-XX:MaxRAMPercentage=${heap:-65}"
    line MODULYARD_DB_URL "${db:-jdbc:postgresql://127.0.0.1:5432/modulyard}"
    line MODULYARD_FILES_URL "${files:-http://127.0.0.1:9000}"
    line MODULYARD_PDF_URL http://127.0.0.1:3000
    line MODULYARD_SECURE_COOKIES true
    local connections; connections=$(setting DB_CONNECTIONS); line MODULYARD_DB_CONNECTIONS "${connections:-20}"
    line MODULYARD_CALLS_FINDERS "$(setting CALL_FINDERS)"
    line MODULYARD_CALLS_RELAYS "$(setting CALL_RELAYS)"
    line MODULYARD_CALLS_RELAY_SECRET "$(setting CALL_RELAY_SECRET)"
    for key in DELIVERY_ROUTING_URL MAP_TILES_URL MAP_FIND_URL MAP_CREDIT; do line "$key" "$(setting "$key")"; done
    line MODULYARD_LEARNING_PLAY_URL "$(setting LEARNING_PLAY_URL)"
    for key in MODULYARD_OWNER_PASSWORD MODULYARD_APP_PASSWORD MODULYARD_SECRET_KEY; do line "$key" "$(setting "$key")"; done
    for key in WEB_URL SIGN_UP_OPEN OPERATORS MAIL_FROM SMTP_HOST SMTP_PORT SMTP_USER SMTP_PASSWORD SMTP_SECURITY FILES_ACCESS_KEY FILES_SECRET_KEY; do line "MODULYARD_$key" "$(setting "$key")"; done
  } > "$settings/backend.env"
  {
    line RUSTFS_ACCESS_KEY "$(setting FILES_ACCESS_KEY)"
    line RUSTFS_SECRET_KEY "$(setting FILES_SECRET_KEY)"
    line RUSTFS_VOLUMES "$data/files"
    line RUSTFS_ADDRESS 127.0.0.1:9000
    line RUSTFS_CONSOLE_ENABLE false
    line RUSTFS_OBS_LOGGER_LEVEL warn
  } > "$settings/files.env")

  local memory; memory=$(setting BACKEND_MEMORY)
  cat > "/etc/systemd/system/$slug-files.service" <<UNIT
[Unit]
Description=$name: files
After=network.target
[Service]
User=$slug
EnvironmentFile=$settings/files.env
ExecStart=$home/rustfs-$RUSTFS
WorkingDirectory=$data
Restart=always
RestartSec=3
NoNewPrivileges=yes
PrivateTmp=yes
ProtectSystem=strict
ReadWritePaths=$data
[Install]
WantedBy=multi-user.target
UNIT
  # A user of its own and no way out to the internet, because it opens files that people sent.
  cat > "/etc/systemd/system/$slug-pdf.service" <<UNIT
[Unit]
Description=$name: PDFs
After=network.target
[Service]
DynamicUser=yes
Environment=HOME=/tmp
ExecStart=/opt/node24/bin/node $home/pdf.mjs
Restart=always
RestartSec=3
MemoryMax=1G
IPAddressAllow=localhost
IPAddressDeny=any
[Install]
WantedBy=multi-user.target
UNIT
  cat > "/etc/systemd/system/$slug-backend.service" <<UNIT
[Unit]
Description=$name: backend
After=network.target postgresql.service $slug-files.service $slug-pdf.service
Wants=$slug-files.service $slug-pdf.service
[Service]
User=$slug
EnvironmentFile=$settings/backend.env
ExecStart=/usr/bin/java -XX:+UseCompactObjectHeaders -jar $home/modulyard.jar
WorkingDirectory=$data
Restart=always
RestartSec=5
TimeoutStopSec=60
SuccessExitStatus=143
MemoryMax=$(echo "${memory:-2g}" | tr a-z A-Z)
NoNewPrivileges=yes
PrivateTmp=yes
ProtectSystem=strict
ReadWritePaths=$data
[Install]
WantedBy=multi-user.target
UNIT

  # Keep what somebody else wrote there.
  if [ -f /etc/caddy/Caddyfile ] && ! grep -q "^# Made by deploy/plain.sh" /etc/caddy/Caddyfile; then mv /etc/caddy/Caddyfile "/etc/caddy/Caddyfile.before-$slug"; fi
  cat > /etc/caddy/Caddyfile <<CADDY
# Made by deploy/plain.sh, which writes it again at each start.
$(setting SITE_HOSTS) {
	encode zstd gzip
	header {
		# Browsers remember for a year to use https only.
		Strict-Transport-Security "max-age=31536000"
		X-Content-Type-Options nosniff
		Referrer-Policy strict-origin-when-cross-origin
		-Server
	}
	request_body {
		max_size 27MB
	}
	# Public websites under /s/ are whole pages made by the backend. Assistants ask at /mcp.
	@backend path /api/* /s/* /mcp /.well-known/oauth-*
	handle @backend {
		reverse_proxy 127.0.0.1:8080
	}
	handle /assets/* {
		root * $home/web
		header Cache-Control "public, max-age=31536000, immutable"
		file_server
	}
	handle {
		root * $home/web
		header Cache-Control no-cache
		header X-Content-Type-Options nosniff
		header Referrer-Policy strict-origin-when-cross-origin
		# Only programs of this server run in the app. No other website may show it inside its own page, except the pages made for that.
		header Content-Security-Policy "script-src 'self' 'wasm-unsafe-eval'; object-src 'none'; base-uri 'self'"
		@closed not path /open/bookings/page/* /help/chat/* /open/chart/*
		header @closed Content-Security-Policy "script-src 'self' 'wasm-unsafe-eval'; object-src 'none'; base-uri 'self'; frame-ancestors 'self'"
		try_files {path} /index.html
		file_server
	}
}
CADDY
  caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile > /dev/null 2>&1 || stop "The name in SITE_HOSTS cannot be used. Look at $ENV."
}

start() {
  root start; ready
  [ -n "$(setting SMTP_HOST)" ] || stop "Put your mail service in $ENV first. Without mail nobody can confirm an account or get a new password."
  programs
  # Maven itself comes from the internet the first time. One hiccup must not stop everything.
  for wait in 5 15 30; do (cd backend && bash ./mvnw -q -v > /dev/null) && break; sleep $wait; done
  (cd backend && bash ./mvnw -q -B -pl app -am package -DskipTests)
  (export PATH=/opt/node24/bin:$PATH; cd web && npm ci --no-audit --no-fund && npm run build)
  place
  install -m 644 backend/app/target/modulyard.jar "$home/modulyard.jar.new"
  mv "$home/modulyard.jar.new" "$home/modulyard.jar"
  install -m 644 deploy/pdf.mjs "$home/pdf.mjs"
  # Pieces of the last version stay, for people who have the app open.
  mkdir -p "$home/web" && cp -r web/dist/. "$home/web/"
  find "$home/web/assets" -type f -mtime +30 -delete
  systemctl daemon-reload
  systemctl enable -q "$slug-files" "$slug-pdf" "$slug-backend" caddy
  systemctl restart "$slug-files" "$slug-pdf" "$slug-backend"
  awake
  systemctl restart caddy
  echo "$name runs at $(setting WEB_URL)"
}

awake() {
  local i
  for i in $(seq 90); do
    if curl -fsS -o /dev/null http://127.0.0.1:8080/actuator/health 2> /dev/null; then return; fi
    sleep 2
  done
  stop "The app did not start. See why: sudo bash deploy/plain.sh logs"
}

backup() {
  root backup; ready
  local tidy=no folder="" word
  for word in "$@"; do if [ "$word" = --tidy ]; then tidy=yes; else folder=$word; fi; done
  folder=${folder:-deploy/backups/$(date -u +%Y-%m-%dT%H-%M-%S)}
  [ ! -e "$folder/database.dump" ] || stop "$folder already holds a backup. Choose another folder."
  # A backup holds everything of every company, so only its maker may read it, also in a folder that others can open.
  local mask; mask=$(umask); umask 077
  mkdir -p "$folder"
  # Half a backup must not look like one.
  trap "rm -f '$folder/database.part' '$folder/files.part'; rmdir '$folder' 2> /dev/null || true" EXIT
  # The database first: a file added in between is then only an extra, never a missing one.
  as_postgres pg_dump -Fc modulyard > "$folder/database.part"
  as_postgres pg_restore --list < "$folder/database.part" > /dev/null || stop "The backup of the database cannot be read. Is the disk full?"
  tar -C "$data/files" -czf "$folder/files.part" .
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
  root restore; ready
  local folder=${1:-}
  [ -f "$folder/database.dump" ] && [ -f "$folder/files.tar.gz" ] || stop "Say which backup: sudo bash deploy/plain.sh restore deploy/backups/<folder> --yes"
  grep -Eq "\"app\": *\"$slug\"" "$folder/backup.json" || stop "This backup is not of $name."
  [ "${2:-}" = --yes ] || stop "This replaces everything in $name with that backup. To go ahead, add --yes"
  gzip -t "$folder/files.tar.gz" || stop "The files in this backup cannot be read."
  # Fill a new database first. The old one is only replaced once that worked, and people can go on until then.
  sql 'DROP DATABASE IF EXISTS modulyard_restored'
  sql 'CREATE DATABASE modulyard_restored OWNER modulyard_owner'
  as_postgres pg_restore --exit-on-error -d modulyard_restored < "$folder/database.dump"
  sql 'REVOKE ALL ON DATABASE modulyard_restored FROM PUBLIC'
  sql 'GRANT CONNECT ON DATABASE modulyard_restored TO modulyard_app'
  systemctl stop "$slug-backend" "$slug-files"
  sql 'DROP DATABASE modulyard WITH (FORCE)'
  sql 'ALTER DATABASE modulyard_restored RENAME TO modulyard'
  find "$data/files" -mindepth 1 -delete
  tar -C "$data/files" -xzf "$folder/files.tar.gz"
  chown -R "$slug:$slug" "$data/files"
  systemctl start "$slug-files" "$slug-backend"
  awake
  echo "The backup is back. $name runs at $(setting WEB_URL)"
}

update() { root update; ready; backup; start; }

case "${1:-}" in
  setup | start | backup | restore | update) "$@" ;;
  status) systemctl --no-pager --lines 0 status "$slug-backend" "$slug-files" "$slug-pdf" postgresql caddy || true ;;
  logs) root logs; journalctl -n 200 -f -u "$slug-${2:-backend}" ;;
  stop) root stop; systemctl disable --now "$slug-backend" "$slug-pdf" "$slug-files" ;;
  *) cat <<'HELP'
Run these with sudo.
deploy/plain.sh setup <name>          Make deploy/server.env, for example: setup app.example.com
deploy/plain.sh start                 Install what is needed, build and start, also after changing server.env
deploy/plain.sh update                Save a backup, then build and start the new version
deploy/plain.sh backup [--tidy]       Save the database and files. --tidy deletes old backups
deploy/plain.sh restore <folder> --yes  Put a backup back
deploy/plain.sh status                Show what runs
deploy/plain.sh logs [backend]        Show what it writes. Also: files, pdf
deploy/plain.sh stop                  Stop it and keep the data
HELP
  ;;
esac
