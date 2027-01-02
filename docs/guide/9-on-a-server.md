# Put it on a server

Rather no Docker, or not sure where to host it? See [Host it without Docker](10-without-docker.md).

The folder `deploy/` runs the app on one Linux server with Docker. That is enough for many companies with hundreds of people. You need:

- a server with 2 processors, 4 GB of memory and 40 GB of disk, with [Docker](https://docs.docker.com/engine/install/). Building there needs 4 GB free. See "Which server?" below for more people, or for less money.
- a name, such as `app.example.com`, whose DNS record leads to the server
- ports 80 and 443 open, and no others besides the one for SSH
- a mail service that gives you an SMTP address

## Which server?

| People at work at the same time | Processors | Memory | Half of all clicks are done in | 95 of 100 in |
|---|---|---|---|---|
| up to 20 | 1 | 2 GB | 0.05 seconds | 1.1 seconds |
| up to 100 | 2 | 4 GB | 0.1 seconds | 2.4 seconds |
| up to 200 | 4 | 8 GB | 0.02 seconds | 0.7 seconds |

These are measurements, not promises. Each person clicked every 2 to 10 seconds: lists, records, searches, reports and new contacts, in a company with about a million rows. In the first two rows others made PDFs meanwhile. The processors ran at 60% of the speed of a current desktop computer, as those of a rented server are mostly slower. Somebody who only has the app open needs next to nothing, so a company can have several times as many people. The slowest clicks are the home page and the search through everything.

1 GB is not enough. With 2 GB, `setup` writes smaller settings into `server.env` by itself. Did you move to a bigger server? Then put `BACKEND_MEMORY=2g`, `HEAP_PERCENT=65`, `DB_CONNECTIONS=20` and `PDFS_AT_ONCE=2` there and run `start` again.

## The first time

Copy the folder of the app to the server, for example with git, and run in it:

```bash
bash deploy/server.sh setup app.example.com
```

This makes `deploy/server.env` with new passwords. Open it, put in your [mail service](11-email.md) and your email address after `OPERATORS`, then:

```bash
bash deploy/server.sh start
```

The first start takes some minutes. The certificate for https comes by itself and renews itself. Open the address, make your account and your company. Then, unless everybody may make a company on your server, set `SIGN_UP_OPEN=false` and run `start` again. People you invite can still join.

There are no sample companies on a server, and the pretend payment and SMS services are off.

## Backups

```bash
bash deploy/server.sh backup
```

saves the database and all files in `deploy/backups`, while people go on working. It checks that both can be read. For one each night, run `crontab -e` and add this line with your own folder:

```
15 2 * * * cd /srv/app && bash deploy/server.sh backup --tidy >> deploy/backup.log 2>&1
```

`--tidy` deletes the script's own backups after 14 days (`KEEP_BACKUP_DAYS`). **A backup on the same server is lost with the server.** Copy the folder somewhere else each night, for example with `rclone` or `rsync`, and keep one copy of `server.env` apart from it: whoever has both can read everything, and without it stored passwords cannot be read.

Put one back with `bash deploy/server.sh restore deploy/backups/<folder> --yes`. Try this on another machine before you need it.

**The whole server is gone.** You need the code, a copy of a backup, and your copy of `deploy/server.env`. On a new server, in this order:

1. Get the code, as at the first time. Do **not** run `setup`, which would make new passwords.
2. Put your copy of `server.env` in the folder `deploy`, and the backup in `deploy/backups`.
3. Run `bash deploy/server.sh start`, and then `bash deploy/server.sh restore deploy/backups/<folder> --yes`.
4. Lead the name to the address of the new server. Until then the certificate is missing.

## A new version

Bring the new files to the server, then run `bash deploy/server.sh update`. It saves a backup, builds, and starts. The app is away for about a minute. The database changes itself when the app starts, and there is no way back except the backup.

## A public demo

Show the app to anybody, without an account. Visitors come in with one click, as the owner of the sample companies. Use a server of its own, **never one with a real company**.

```bash
bash deploy/server.sh demo demo.example.com
```

```bash
bash deploy/server.sh start
```

Everybody shares the same companies, so some things are switched off: passwords, members, roles, company settings, connections, automations and uploads. No mail or message leaves the server, and search engines are asked to stay away. Put it back every night with this line in `crontab -e`. The page is away for a few minutes meanwhile, and the dates of the samples are new again:

```
30 3 * * * cd /srv/demo && bash deploy/server.sh demo-reset --yes >> deploy/demo.log 2>&1
```

## Other ways

**A server with 2 GB.** It runs the app, but cannot build it. Build on your own computer and send the result over: `bash deploy/server.sh carry person@server`. On the server, put the line `VERSION=carried` in `deploy/server.env` once, and run `bash deploy/server.sh update`. From then on nothing is built there, also not by `restore`.

**Images from a registry.** Build and push `<your address>-backend` and `<your address>-web` from your build service. On the server put `IMAGES=registry.example.com/me/app` and `VERSION=1.4.0` in `deploy/server.env` before `start`. Nothing is built then.

**A database from your cloud.** Use PostgreSQL 18. Make the two people and the database with the commands in `docker/db/init.sh`, and set `DB_URL=jdbc:postgresql://host:5432/modulyard?sslmode=verify-full` with their passwords in `server.env`. The database in Docker then stays empty, and `backup` and `restore` do not cover yours: use what your cloud offers. The app must not sign in as somebody who may ignore row rules, or companies would no longer be kept apart.

**Files at your cloud.** Any service that speaks S3 and takes the address of the bucket after the name of the host works. Set `FILES_URL`, `FILES_ACCESS_KEY` and `FILES_SECRET_KEY`.

**There is a web server already.** Set `HTTP_PORT` and `HTTPS_PORT` to free ports, and let yours pass everything on to the one for https, also WebSockets. Add its address to `trusted_proxies` in `deploy/Caddyfile`, or everybody shares one limit for wrong passwords.

**Bought courses.** Give them a second name, such as `courses.example.com`, that leads to the same server. Add it to `SITE_HOSTS` after a comma and set `LEARNING_PLAY_URL=https://courses.example.com`. Nobody signs in there, so a course cannot act as the person who takes it.

**Several servers at once, or Kubernetes.** There is no recipe for this. The images work there, but only one backend may run: live chat and the limits for wrong passwords are kept in its memory.

## Look after it

- `bash deploy/server.sh status` shows what runs, `logs backend` what it writes. `https://app.example.com/api/system/status` can be watched by any service that tells you when a page is away. It answers 503 when the database or the files are away, and when the disk has less than 1 GB left.
- Install the updates of the server, and update the images when a new version of the app names newer ones.
- Watch the disk. Files and backups grow, the logs do not. On a full disk nothing can be saved: people read that the disk is full, tills and phones keep their work and send it later. Make room, and everything goes on by itself. Never delete anything inside the database's own folder.
