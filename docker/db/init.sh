#!/bin/bash
# Runs once, when the database is first created.
# The owner changes tables. The app only reads and writes rows, and cannot
# bypass row-level security.
set -euo pipefail

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
  -v owner_password="$MODULYARD_OWNER_PASSWORD" \
  -v app_password="$MODULYARD_APP_PASSWORD" <<'SQL'
CREATE ROLE modulyard_owner LOGIN PASSWORD :'owner_password' NOSUPERUSER NOBYPASSRLS;
CREATE ROLE modulyard_app LOGIN PASSWORD :'app_password' NOSUPERUSER NOBYPASSRLS;
CREATE DATABASE modulyard OWNER modulyard_owner;
REVOKE ALL ON DATABASE modulyard FROM PUBLIC;
GRANT CONNECT ON DATABASE modulyard TO modulyard_app;
SQL
