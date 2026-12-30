# Upgrade Modulyard and keep your data

Update the app you already use. Keep its settings and storage so the new version can open the same companies, records and uploaded files. These steps apply to apps made with one module, a kit, or all modules.

## On your computer with Docker

Open a terminal in the folder of your existing app. Start Docker Desktop and keep the app running for the backup.

1. Run `node dev.mjs backup`. Save the backup folder somewhere safe, and keep a secure copy of your `.env` file separately. The backup contains the database and uploaded files. The `.env` file holds the key needed to read stored connection passwords.
2. If you made your app with `create-modulyard`, follow the [upgrade guide for generated apps](../guide/6-change-an-app.md#get-the-latest-version). Run `node cli/modulyard.mjs upgrade` to preview the changes. When you are ready, run `node cli/modulyard.mjs upgrade --apply`. If you run Modulyard from a Git checkout, bring the intended release into that checkout using your usual release process.
3. From the same app folder, run `node dev.mjs full`. This builds and starts the updated app using the existing Docker storage. `node dev.mjs down` stops the app and keeps its data. `node dev.mjs reset --yes` and `docker compose down -v` delete local data, so avoid them during an upgrade.
4. Sign in, open your existing company, and check a few familiar records and an uploaded file before your team resumes work.

## On a server

Schedule a short maintenance window and bring the new release into the existing deployment. Keep `deploy/server.env` and the current database and file storage.

- **With Docker:** Run `bash deploy/server.sh update`. It takes a backup before starting the new version. See the [Docker server guide](../guide/9-on-a-server.md#a-new-version) for deployment options.
- **Without Docker:** Run `sudo bash deploy/plain.sh update`. It takes a backup before starting the new version. See the [server guide without Docker](../guide/10-without-docker.md#a-new-version).

If you use managed PostgreSQL or external file storage, take a backup through your provider before upgrading. Use the checks in step 4 once the app is back online.

## What happens to the database

When the updated app starts, Flyway checks the migration history stored in the database. It applies the pending migrations for your installed modules in order and records each one it completes. A migration can add a table for a feature or fill in a new field on existing records. The changes happen in the same database, so the app continues using your existing records. There is no SQL to run by hand. On a fresh install, Flyway uses those same migrations to set up an empty database.

If the app fails to start, check the backend logs. On your computer, run `docker compose logs backend`. On a server, use the logs command in your server guide. Keep the pre-upgrade backup. If you need to roll back after migrations have run, restore that backup along with the previous app version. Replacing the app code alone leaves the database at the newer version, and restoring a backup replaces changes made after it was taken. Follow the restore steps for [your computer](../guide/6-change-an-app.md#get-the-latest-version), a [Docker server](../guide/9-on-a-server.md#backups), or a [server without Docker](../guide/10-without-docker.md#backups).
