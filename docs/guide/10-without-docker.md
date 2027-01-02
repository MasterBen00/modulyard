# Host it without Docker

Put the whole app on a server at AWS, Hostinger, DigitalOcean, Hetzner or any other company that rents out Linux servers, without Docker. One script installs everything.

Do you not mind Docker? Then [Put it on a server](9-on-a-server.md) is the other way. Both need the same kind of server.

## Where can I host it?

The app is a program that runs all the time, with a database next to it. So it needs **a whole server**, mostly sold as a VPS, cloud server, instance or droplet. Hosting that is made for simple websites does not work.

| Where | Can it run the app? | What to choose |
|---|---|---|
| **AWS** | yes | EC2. See [AWS](#aws) |
| **Hostinger** | yes, on a VPS | a **VPS** plan. Their web hosting, WordPress and website builder plans cannot. See [Hostinger](#hostinger) |
| **DigitalOcean, Hetzner, Linode, Vultr, OVH, Google Cloud, Azure** | yes | a normal Linux server with Debian 13. See [Any other company](#any-other-company) |
| **Your own computer in the office** | yes | Debian 13 on it, and an address that leads to it |
| **Cloudflare** | not the app itself | Workers and Pages cannot run it. Use Cloudflare for your domain name, in front of a server from this list. See [Cloudflare](#cloudflare) |
| **Vercel, Netlify, GitHub Pages** | no | they are for websites, not for an app with a server and a database |
| **Shared hosting with cPanel** | no | ask the same company for a VPS |

## What you need

- **A server with Debian 13**, 2 processors, 4 GB of memory and 40 GB of disk. That is enough for about 100 people at work at the same time. See [Which server?](9-on-a-server.md#which-server). Use it only for this app: the script sets up its web server and database.
- **A domain name**, such as `example.com`. The app gets a name under it, such as `app.example.com`.
- **[A mail service](11-email.md)** that gives you an SMTP address, a user and a password. Your email company may have one. Others are Amazon SES, Brevo, Mailgun and Postmark. Use port 587 or 465: many hosting companies block port 25. Without mail nobody can confirm an account.

## Step 1: get the server

### AWS

1. Open **EC2** and choose **Launch instance**.
2. As the image, search for **Debian 13** and take the one by Debian.
3. As the type, choose one with 2 vCPU and 4 GB of memory, such as `t3.medium`.
4. Make a key pair and save the file. You sign in with it.
5. Under the network settings, allow **SSH** from your own address, and **HTTP** and **HTTPS** from anywhere.
6. Set the disk to 40 GB and launch it.
7. Give it an **Elastic IP**, or its address changes when it is stopped and started.

Sign in with `ssh -i your-key.pem admin@<address of the server>`.

### Hostinger

1. Buy a **VPS** plan with at least 4 GB of memory.
2. When it asks for the operating system, choose **Debian 13**. If your server is there already, change the operating system in its panel. That deletes everything on it.
3. Set a strong password for `root`, or add an SSH key.
4. Copy the IP address from the panel. If you turned on a firewall there, allow ports 22, 80 and 443.

Sign in with `ssh root@<address of the server>`.

### Any other company

Make a server with **Debian 13**, 2 processors, 4 GB of memory and 40 GB of disk. Allow ports 22, 80 and 443 and no others. Sign in as they tell you.

## Step 2: point your name to the server

Where you manage your domain, add a DNS record:

| Type | Name | Value |
|---|---|---|
| A | `app` | the IP address of the server |

### Cloudflare

If your domain is at Cloudflare, add the same record there and set it to **DNS only** (the grey cloud). The server then gets its https certificate by itself, and the app sees the real address of each visitor, which it needs for its limits on wrong passwords.

Wait until `ping app.example.com` shows the address of your server. That can take some minutes.

## Step 3: put the app on the server

Your app has to be in a git repository of your own, for example a private one at GitHub. [Set it up](../using/1-set-up.md) shows how to make the app. The server downloads it from there.

On the server, run these one after another. Use the address of your own repository in the second one, and your own name in the last one:

```bash
sudo apt-get update && sudo apt-get install -y git
```

```bash
sudo git clone https://github.com/you/my-app.git /srv/app
```

```bash
cd /srv/app
```

```bash
sudo bash deploy/plain.sh setup app.example.com
```

For a private repository, GitHub asks for a name and a password. The password is an [access token](https://docs.github.com/en/authentication/keeping-your-account-and-data-secure/creating-a-personal-access-token), not the one you sign in with.

Is there no `sudo` on your server? Then you are `root` already. Leave the word out.

This made the file `deploy/server.env` with new passwords in it. Open it:

```bash
sudo nano deploy/server.env
```

Fill in `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER` and `SMTP_PASSWORD` from your mail service. Make `MAIL_FROM` an address that service may send from, and put your own email address after `OPERATORS=`. Save with Ctrl+O and Enter, and close with Ctrl+X.

## Step 4: start it

```bash
sudo bash deploy/plain.sh start
```

The first time takes about ten minutes, longer on a small server. At the end it says at which address the app runs.

1. Open the address in your browser.
2. Choose **Create an account**. It asks for your company too.
3. Press the link in the email you get. This also shows that your mail service works.
4. [Your first day](../using/2-first-day.md) goes on from here.
5. Unless everybody may make a company on your server, put `SIGN_UP_OPEN=false` in `deploy/server.env` and run `start` again. People you invite can still join.

It starts again by itself when the server restarts.

## Backups

```bash
sudo bash deploy/plain.sh backup
```

saves the database and all files in `deploy/backups` while people go on working. For one each night, run `sudo crontab -e` and add:

```
15 2 * * * cd /srv/app && bash deploy/plain.sh backup --tidy >> deploy/backup.log 2>&1
```

`--tidy` deletes backups older than 14 days. **A backup on the same server is lost with the server**, so copy the folder somewhere else too, and keep a copy of `deploy/server.env` apart from it. Without that file, stored passwords in a backup cannot be read.

Put one back with `sudo bash deploy/plain.sh restore deploy/backups/<folder> --yes`.

## A new version

```bash
cd /srv/app && sudo git pull && sudo bash deploy/plain.sh update
```

It saves a backup, builds the new version and starts it. The app is away for about a minute.

## When something does not work

| What you see | What to do |
|---|---|
| The browser says the site cannot be reached | Check that ports 80 and 443 are open at your hosting company, and that `ping app.example.com` shows the address of your server |
| The browser warns about the certificate | The name did not lead to the server yet when it started. Wait some minutes, then run `sudo systemctl restart caddy` |
| No email comes | Look at `sudo bash deploy/plain.sh logs`. Mostly the password is wrong, or `MAIL_FROM` is not an address your mail service allows |
| `The app did not start` | Look at `sudo bash deploy/plain.sh logs` |
| It stops while building, with `Killed` | The server has too little memory. It needs 4 GB |
| A PDF cannot be made | Look at `sudo bash deploy/plain.sh logs pdf` |

`sudo bash deploy/plain.sh status` shows what runs.

## What the script installs

| Program | For | From |
|---|---|---|
| Java 25 | the app itself | Debian |
| PostgreSQL 18 | the database | PostgreSQL |
| RustFS | files that people upload | its page on GitHub, checked |
| Chromium and LibreOffice | PDFs | Debian |
| Tesseract | reading words in scans | Debian |
| Caddy | https and the web pages | Debian |
| Node 24 | building the web pages, and passing PDFs on | nodejs.org, checked |

Only Caddy can be reached from outside. The data is in PostgreSQL and in a folder under `/var/lib`. Get the updates of the server regularly with `sudo apt-get update && sudo apt-get upgrade`.

**A database from your cloud**, such as Amazon RDS: make the two people and the database with the commands in `docker/db/init.sh`, and set `DB_URL` in `deploy/server.env`. `backup` and `restore` do not cover it then. **Files at your cloud**: set `FILES_URL`, `FILES_ACCESS_KEY` and `FILES_SECRET_KEY`. At Amazon S3 the bucket must be in `us-east-1`. Neither has been tried with this script, so test it with an upload and a download before you count on it.
