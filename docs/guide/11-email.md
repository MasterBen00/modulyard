# Send real email

The app sends invitations, sign-in links, quotes, invoices, order confirmations and reminders. Where they go depends on where it runs:

| Where | What happens to emails |
|---|---|
| On your own computer | They stay in a test mailbox on this computer, so nobody gets a trial email by accident. The start message shows its address after "Test emails" |
| On a server | They go to the real inbox, through the mail service you fill in. The app does not start without one |

## 1. Choose a mail service

The app speaks SMTP, which nearly every mail service offers. These are common ones. Check the values in your own account, because services change them.

| Service | Server | Port | Security | User and password |
|---|---|---|---|---|
| Hostinger email | `smtp.hostinger.com` | 465 | `ssl` | The full email address and its password |
| Gmail or Google Workspace | `smtp.gmail.com` | 587 | `starttls` | The full address and an **app password**, not your own one |
| Brevo | `smtp-relay.brevo.com` | 587 | `starttls` | The SMTP login and an SMTP key, not an API key |
| Amazon SES | `email-smtp.<region>.amazonaws.com` | 587 | `starttls` | SMTP credentials made in SES, not your AWS keys |
| Mailgun | `smtp.mailgun.org`, or `smtp.eu.mailgun.org` in Europe | 587 | `starttls` | The SMTP credentials of your domain |
| Postmark | `smtp.postmarkapp.com` | 587 | `starttls` | The server API token, as both |

- **Just starting?** The mailbox that came with your domain is enough for a few emails a day.
- **A shop, or newsletters?** Use a service made for it, such as Brevo, Amazon SES, Mailgun or Postmark. A normal mailbox may only send a limited number each day: about 500 with a free Gmail account.
- **Gmail** gives an app password only when two-step sign-in is on. Make one in your Google account and type it without the spaces.
- **Microsoft 365** is ending SMTP with a password, so do not choose it for a new app. The app cannot sign in there in the newer way yet.

## 2. Prove that the domain is yours

Without this, your emails land in spam or are refused. Your mail service shows the exact records. Add them where you manage the DNS of your domain:

- **SPF** says which services may send for your domain.
- **DKIM** signs each email.
- **DMARC** says what to do with emails that fail. Begin with `v=DMARC1; p=none`.

It can take from minutes to a day before everybody sees them.

## 3. Fill it in

### On a server

Open `deploy/server.env` in the folder of the app:

```text
SMTP_HOST=smtp.example.com
SMTP_PORT=587
SMTP_USER=no-reply@example.com
SMTP_PASSWORD=the-password-from-your-mail-service
SMTP_SECURITY=starttls
MAIL_FROM=My Shop <no-reply@example.com>
```

Then start again. With Docker:

```bash
bash deploy/server.sh start
```

Without Docker:

```bash
sudo bash deploy/plain.sh start
```

### On your own computer

You need this only to try real emails. **Use an app without sample companies**, made with `--empty`. The sample companies have made-up customers, and the app would write to them.

Open `.env` in the folder of the app and add:

```text
MODULYARD_SMTP_HOST=smtp.example.com
MODULYARD_SMTP_PORT=587
MODULYARD_SMTP_USER=no-reply@example.com
MODULYARD_SMTP_PASSWORD=the-password-from-your-mail-service
MODULYARD_SMTP_SECURITY=starttls
MODULYARD_MAIL_FROM=My Shop <no-reply@example.com>
```

`SMTP_PORT` and `MAIL_PORT` in the same file belong to the test mailbox. Leave them as they are. Start again:

```powershell
node dev.mjs full
```

The last line now says "Emails are real". Links in these emails begin with `localhost`, so they only open on this computer. To go back to the test mailbox, delete the lines and start again.

### What each setting means

| Setting | Meaning |
|---|---|
| `SMTP_SECURITY` | `starttls` mostly goes with port 587, `ssl` with port 465. `none` only for a test mailbox, because the password would travel unprotected |
| `MAIL_FROM` | The name and address people see. It must be an address your mail service may send from |
| `SMTP_PASSWORD` | Does it have a `$`, a `#` or a space in it? With Docker, put it between single quotes: `'pa$$word'`. Without Docker, make one without these signs |

Keep both files private, and never put them in git.

## 4. Test it

1. Open **Settings**, **Members**, **Invite someone**, and type another address of your own.
2. Look in that inbox, and in the spam folder.
3. Or choose **Forgot password** on the sign-in page.

## Emails coming in

- **Help desk:** an owner adds a mailbox under **Settings**, **Mailboxes**. The app reads it every 5 minutes, and each email becomes a request. [Help desk](https://modulyard.baniamin.com/docs/modules/helpdesk/) tells more.
- **Sales:** each seller can connect their own under **CRM**, **My mailbox**, so emails with a customer appear at that customer. [CRM](https://modulyard.baniamin.com/docs/modules/crm/) tells more.

## No email comes

| What you see | What to do |
|---|---|
| The app does not start and names `SMTP_HOST` | Fill in the mail service first |
| "Authentication failed", or 535 | Wrong user or password. Many services want an app password or a special SMTP key |
| "Sender not allowed", or 550 and 553 | `MAIL_FROM` is not an address this service may send from |
| "Connection timed out" | Port 25 is closed at most hosting companies. Use 587 or 465 |
| Nothing is wrong, but it lands in spam | SPF, DKIM or DMARC is missing. See step 2 |
| It worked and then stopped | You may have reached the daily limit of your mailbox |

What the app writes about it, on a server with Docker:

```bash
bash deploy/server.sh logs backend
```

Without Docker it is `sudo bash deploy/plain.sh logs`, and on your own computer:

```powershell
docker compose logs backend --tail 200
```

An email that could not be sent is tried again by itself, up to six times.
