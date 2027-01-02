#!/usr/bin/env bash
# The worst day of a server, played before it comes: install, work, back up, lose everything, and bring it back.
#   plain    deploy/plain.sh on a new Debian 13, without Docker
#   docker   deploy/server.sh, here on this computer
set -euo pipefail
cd "$(dirname "$0")/.."
way=$1 code=$PWD name=app.practice.internal work=$(mktemp -d)
part() { printf '\n== %s (%s)\n' "$*" "$(date +%T)"; }

if [ "$way" = plain ]; then
  docker build -q -t new-server - <<'IMAGE' > /dev/null
FROM debian:13
RUN apt-get update -q && apt-get install -yq --no-install-recommends systemd systemd-sysv dbus cron procps iproute2 ca-certificates
CMD ["/sbin/init"]
IMAGE
  on() { docker exec -i server bash -c "cd /srv/app && $1"; }
  new_server() {
    docker run -d --name server --privileged --cgroupns=host -v /sys/fs/cgroup:/sys/fs/cgroup:rw --tmpfs /run --hostname server new-server > /dev/null
    docker exec server mkdir -p /srv/app
    git archive HEAD | docker exec -i server tar -x -C /srv/app
    for _ in $(seq 30); do docker exec server systemctl is-system-running 2> /dev/null | grep -Eq 'running|degraded' && break; sleep 1; done
  }
  lose_it() { docker rm -f server > /dev/null; }
  address() { docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' server; }
  sql() { docker exec -i server runuser -u postgres -- psql -d modulyard -At; }
  script=deploy/plain.sh
else
  on() { (cd "$work/server" && bash -c "$1"); }
  new_server() { mkdir "$work/server"; git archive HEAD | tar -x -C "$work/server"; }
  lose_it() { on 'docker compose -p modulyard-server -f deploy/compose.yaml --env-file deploy/server.env down -v' > /dev/null 2>&1; rm -rf "$work/server"; }
  address() { echo 127.0.0.1; }
  sql() { docker exec -i modulyard-server-db-1 psql -U postgres -d modulyard -At; }
  script=deploy/server.sh
fi

jar=$work/cookies
ask() { # method path, then more for curl
  local method=$1 path=$2; shift 2
  curl -fsSk --resolve "$name:443:$(address)" -b "$jar" -c "$jar" -X "$method" -H "X-XSRF-TOKEN: $(awk '$6 == "XSRF-TOKEN" { print $7 }' "$jar" 2> /dev/null)" "$@" "https://$name$path"
}
json() { ask "$1" "$2" -H 'Content-Type: application/json' -d "$3"; }
# The certificate of a new server takes some seconds.
answers() { for _ in $(seq 30); do if ask GET /api/auth/start > /dev/null 2>&1; then return; fi; sleep 2; done; ask GET /api/auth/start; }
# How many rows each table has, and a sum over all that is in them. Jobs go on by themselves and change theirs.
fingerprint() {
  sql <<'SQL'
SELECT table_schema || '.' || table_name || ' ' || (xpath('/row/h/text()', query_to_xml(format('SELECT count(*) || '':'' || coalesce(md5(string_agg(t::text, ''|'' ORDER BY t::text)), '''') AS h FROM %I.%I t', table_schema, table_name), false, true, '')))[1]
FROM information_schema.tables
WHERE table_type = 'BASE TABLE' AND table_schema NOT IN ('pg_catalog', 'information_schema') AND table_schema || '.' || table_name NOT IN ('platform.job', 'platform.company') ORDER BY 1
SQL
}

part "A new server"
new_server
on "bash $script setup $name"
on "sed -i 's/^SMTP_HOST=.*/SMTP_HOST=mail.invalid/' deploy/server.env"
on "bash $script start"

part "Somebody works on it"
answers
json POST /api/auth/sign-up '{"name":"Ann Lee","email":"ann@example.com","password":"a long practice password","companyName":"Practice Ltd","countryCode":"GB","currencyCode":"GBP","timeZone":"Europe/London"}' > /dev/null
contact=$(json POST /api/records/contacts.contact '{"name":"First customer","kind":"PERSON"}' | sed 's/.*"id":"\([0-9a-f-]*\)".*/\1/')
seq 60000 > "$work/notes.txt"
ask POST "/api/files/of/contacts.contact/$contact" -F "file=@$work/notes.txt;type=text/plain" > /dev/null

part "A backup, copied to another place"
on "bash $script backup --tidy"
fingerprint > "$work/before"
on "tar -c deploy/server.env deploy/backups" > "$work/away.tar"

part "The server is gone"
lose_it

part "Another one, with the copy of server.env and the backup"
new_server
on "tar -x" < "$work/away.tar"
on "bash $script start"
on "bash $script restore deploy/backups/2* --yes"

part "Is everything back?"
fingerprint > "$work/after"
diff "$work/before" "$work/after"
rm "$jar"
answers
json POST /api/auth/sign-in '{"email":"ann@example.com","password":"a long practice password"}' > /dev/null
file=$(ask GET "/api/files/of/contacts.contact/$contact" | grep -o '"id":"[0-9a-f-]*"' | head -1 | cut -d'"' -f4)
ask GET "/api/files/$file" | cmp - "$work/notes.txt"
echo "Yes: $(wc -l < "$work/after") tables, the person and the file."

part "An update"
on "bash $script update"
answers
ask GET /api/auth/me > /dev/null
echo "Still signed in."
