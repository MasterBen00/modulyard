# 06 CRM

Find customers, follow up on time and win more deals.

**Used by:** sales and marketing. **Needs:** 01.

## V1

- [x] Leads from forms, import, email and manual entry
- [x] Duplicate check and lead source
- [x] Assignment by area, product, workload or turn
- [x] Convert a lead to a contact and deal without retyping
- [x] Several pipelines with a drag-and-drop board
- [x] Deal value, chance, expected date, competitors and next step
- [x] Required information before a deal moves forward
- [x] Calls, meetings, emails, notes and tasks on one timeline
- [x] Email templates and calendar connection
- [x] Alerts for deals with no next step or no recent activity
- [x] Won and lost reasons
- [x] Reports: pipeline, forecast, conversion, source and activity

## Full

- [x] Two-way email sync with the own mailbox of each seller, with private mail kept private
- [x] Follow-up sequences that stop when the person replies
- [x] Lead score with visible reasons
- [ ] Phone and WhatsApp connectors
- [x] Meeting link with team availability: a page with free times of one person or everybody, leaving out meetings, bookings, leave and holidays
- [x] Account plans and decision maker map
- [x] Deals shared by several sellers: each part counts for the target of that seller, the rest for the owner
- [x] Mutual action plans with dated agency and customer commitments. The customer can record a named acknowledgment through a revocable link that expires after 30 days.
- [x] Areas, quotas and forecast sign-off
- [x] Partner and referral deals: a partner has a part in percent, a deal says who brought it, and a report shows what each partner gets
- [x] Sales guides shown at each stage
- [x] Business card scan: the photo is read on your own server and not kept
- [x] AI summaries and drafts, off by default and always reviewed
- [x] Win and loss analysis
- [x] Customer health with visible reasons from every module, and renewal deals made in time

## Must always be true

- Converting a lead twice does not make two customers.
- Stage history keeps the time spent in each stage.
- A person who opts out receives no more sequences.
- Forecast totals equal the deals listed under them.

## Explain it

A lead score of 72 lists each point gained or lost, and why.

## Main records

Lead, Deal, Pipeline, Stage, Stage history, Activity, Sequence, Score rule, Area, Forecast.

## How to use it

**Start.** Open Deals and choose "Make the first pipeline". It makes a pipeline with four stages, some sources and some reasons. Change them under CRM: a stage says how likely a deal is to be won there, and what a deal needs before it may enter. Skipping a stage does not skip what it asks for.

**Leads.** Add them by hand, import a file, use a web form, or send in emails (see below). An assignment rule gives a new lead to the next person in turn, or to the person with the fewest open leads and deals. The first rule that fits is used. Its area comes from the town, and "Interested in" stands for the product or service. Tick "Keep this with me", or choose an owner, to pass the rules by.

**Convert.** This makes the organisation, the person and the deal. A contact with the same email is used again. The deal also shows what happened with the lead.

**Quotes.** With Sales in the same app, a deal has the button "Make a quote". The quote starts with the customer and the value of the deal, and the deal lists its quotes with their state and the order that came out of them. When the customer accepts one, here or on their own page, the deal takes its value and is won. If the deal still misses something your stages ask for, its owner is told what to fill in. Somebody who may not see quotes does not see them on the deal either.

**Alerts.** Each morning the owner hears about open deals with no next step, and about deals where nothing happened for the number of days set on the pipeline. The same thing is told again after a week. A next step is a text on the deal (if it has a date, one that has not passed), a planned call or meeting, or an open task.

**Emails.** Templates can use {name}, {first_name}, {organisation}, {deal}, {value}, {me} and {company}. Every email has a link for "no more emails". Someone who used it cannot be emailed from CRM again, whichever lead or deal it is about. Follow-up sequences will use the same choice.

**Your own mailbox.** CRM, My mailbox reads the mail you get and send, over IMAP. Only mail with a lead, a customer of an open deal or a contact that you may see is written at that record. Everything else leaves no trace here, and neither does mail between colleagues, mail marked private, or mail with addresses you name. You choose if colleagues read the whole mail, only the subject, or only that there was one, and can change it for each mail. "Take the words out" removes the text for good. Mail from before you connected stays out. Attached files are named, not kept. Microsoft 365 no longer lets programs sign in with a password, so its mailboxes cannot be read yet.

**Calendar.** CRM, Calendar address gives you a secret address for your calendar app. It shows your own calls, meetings and dated next steps. It is read only: changes are made here. A new address ends the old one, and it stops when you leave the company.

**Web form.** Each web form has its own public address to link to. A hidden field catches spam, and one internet address can send a form 10 times in 10 minutes (`modulyard.crm.form-sends-per-10-minutes`). Somebody who already has an open lead or deal with that email does not become a second lead: the message goes on that timeline and the owner is told.

## Leads from email

There is no mailbox reader. Any mail service or script that can call a web address can pass emails on, using an API key whose role may add leads (Settings, API keys):

```
POST /api/m/crm/inbound-email
Authorization: Bearer <your API key>
Content-Type: application/json

{ "messageId": "<the email's Message-ID>", "from": "Ada Example <ada@example.test>", "subject": "Prices", "text": "What does a desk cost?" }
```

`fromName` can be sent separately. The answer says where the email went: `{ "type": "crm.lead", "id": "…", "added": true }`. Sending the same `messageId` again changes nothing. An address with an open lead or deal is added to that timeline. Others become a lead with the source "Email", given out by the assignment rules.
