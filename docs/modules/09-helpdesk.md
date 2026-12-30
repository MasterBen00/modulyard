# 09 Help desk

Answer every customer request on time, in one place.

**Used by:** support staff, managers, customers. **Needs:** 01.

## V1

- [x] Tickets from email, web form, portal, API and manual entry
- [x] Email replies join the right ticket
- [x] Teams, queues, priority, type and tags
- [x] Assignment by hand, turn, workload or skill
- [x] Public replies and private notes
- [x] Saved replies with customer details filled in
- [x] First reply and solution targets, using working hours and holidays
- [x] Target clock pauses while waiting for the customer
- [x] Warnings and escalation before a target is missed
- [x] Merge, split and link tickets
- [x] Warning when two people answer together
- [x] Customer view: contacts, orders, invoices and past tickets
- [x] Help articles with search and feedback
- [x] Satisfaction survey
- [x] Reports: volume, speed, targets, reopened and satisfaction

## Full

- [x] Live chat and chat widget for any website. A chat is a ticket, so nothing is lost when either side leaves
- [x] WhatsApp: customers write to your number, it becomes a ticket, and your answer goes back there
- [ ] Messenger and phone connectors
- [x] Support plans with included tickets and their own service target
- [x] Support plans with included hours
- [x] Warranty and repair cases with parts and labour. Once the repair is ready, Finance can create a draft invoice for chargeable lines. When Inventory is installed, a Support agent can issue catalogue parts from the selected warehouse.
- [x] Field visits: week plan, way there, checklist, parts, photos, signature and offline use
- [x] Follow-up work: a ticket starts a project task or a deal, and its agent hears when that ends
- [x] Problem and incident records linking many tickets
- [x] Status announcements to affected customers
- [x] Community questions: customers ask and answer in the help centre, and a colleague checks everything first
- [x] Internal help desk for staff
- [x] Quality review of answers
- [x] AI article suggestions and drafts, with a person sending (ask the AI helper about a ticket)
- [x] Spam and mail loop protection

### Live chat

Switch on **Customers can chat with us** in the settings. The help page then offers a chat, and one line puts a chat button on any website. Whoever has **Live chats** open takes the chats; when nobody has, the customer is told so and gets the answer by email. Answers appear in the window while the customer looks at it. When they left before reading, the answer goes to their email address two minutes later. The email address is typed by the customer, and nobody has checked it.

### Visits to customers

**Kinds of visits** hold the usual time and a checklist. A visit can come from a ticket, and nobody can be planned at two places at once. **Visit plan** shows seven days of everybody, and what still needs a person or a time. Whoever goes uses **My visits** on the phone. It works without a connection: the way there, the checklist, parts, photos, the report and the signature are kept on the phone and sent later. The ticket gets a private note when the visit is done.

Parts used are written down only. They take nothing from the stock and make no invoice. The order of the visits follows the planned times, and the map opens in Google Maps.

### Colleagues ask too

Tick **Colleagues can ask here** on a queue, for example "Computers and office". Every member of the company then finds it under **Ask our team**, without any permission, and sees only their own requests. The team works on them like on other tickets, with the same targets. Articles with the state **Only for our staff** are shown there and never on the public help page. People who may see tickets see these requests too, so personal matters belong in HR, not here.

## Must always be true

- A private note is never sent to a customer.
- A customer sees only their own or their organisation's tickets.
- An automatic reply cannot start an endless loop.
- Changing a target does not rewrite past results.

## Explain it

"Due in 2 hours" shows the plan, working hours, pauses and holidays used.

## Main records

Ticket, Message, Queue, Service target, Target clock, Saved reply, Article, Survey, Support plan, Field visit.

## How customers reach you

Customers have no accounts. There are three ways in:

- **Help page**, `/help/<company id>`: public help articles and the web form. Switch both on under Help desk, Help desk settings, where the address is shown too.
- **Their own ticket**, `/help/t/<secret address>`: read it, answer, say it is solved, rate it, ask something new. The address is signed, belongs to one ticket and is only sent to the customer's email address. It stops working when the ticket gets another customer. Anyone who has the address can read the ticket, so treat it like a key.
- **Email**, once a mail service is connected as below.

## Connecting your email

The easy way: an owner adds the mailbox under Settings, Mailboxes. It is read by IMAP every 5 minutes, and nothing in it is changed. Services that only allow a sign-in on their own page, such as Microsoft 365, do not work this way.

The other way is for mail services that hand in each message at once. Steps 1 and 2 count for both ways.

1. Set the address of the help desk in the settings, such as `help@example.com`. Use at most 18 letters before the @.
2. Tell your mail service to accept `help+anything@example.com` too. Most call this plus addressing or a catch-all. Answers from customers come back to such an address, and the part after the plus is a signature that shows which ticket they belong to.
3. Make a role with only the permission "Hand in email for the help desk", and an API key with that role.
4. Let the mail service, or a small script beside it, send every message to `/api/m/helpdesk/email` with the header `Authorization: Bearer <key>`.

Send the message exactly as it arrived when you can:

```
curl --data-binary @message.eml -H "Content-Type: message/rfc822" -H "Authorization: Bearer $KEY" https://your-address/api/m/helpdesk/email
```

Or send it in parts, as `application/json`:

```json
{
  "from": "Rima Das <rima@example.test>",
  "to": ["help@example.com"],
  "subject": "Broken lamp",
  "text": "It arrived broken.",
  "headers": { "Message-ID": "<1@example.test>", "Auto-Submitted": "no", "References": "" }
}
```

Give `html` when there is no `text`, and `files` with the names of attached files. Send all headers you have. Without `Message-ID` the same mail handed in twice makes two tickets, and without `Auto-Submitted`, `Precedence`, `List-Id` and `Return-Path` automatic mail cannot be recognised.

The answer says what happened: `new`, `answer` (joined its ticket), `known` (handed in before) or `ignored` (our own mail).

- A mail joins a ticket only by the signature in the address it was sent to, or in the headers `In-Reply-To` and `References`. The ticket number in the subject is not enough, because anyone could guess it.
- Automatic mail is kept, but never gets an automatic answer and does not reopen a ticket. One address gets at most 3 automatic mails in 24 hours.
- Files a customer sends by email or WhatsApp are put on the ticket: PDF, pictures, text and Office files up to 25 MB each, at most 20 in one mail. Anything else is named in a private note.
- The size limit is 20 MB for one mail. API keys also have a limit for each minute, so let your mail service try again when it gets the answer 429.

## How targets are counted

The queue's service target gives the hours for each priority. Time counts only inside the working hours, in their time zone, without holidays, and not while the ticket waits for the customer. The hours, holidays and goals are copied to the ticket when its clock starts, so changing them later leaves old results and running clocks alone. Another queue or priority on a ticket gives it the target of that queue or priority, counted from the same start. A ticket that is opened again gets a new clock for its solution, and the first result stays.

## Follow-up work

On a ticket, **Follow-up work** adds a task to a project, or a deal for the customer. You need the right to add tasks or deals. When it is finished, won or lost, the ticket gets a private note and the person who has the ticket is told, so they can answer the customer. The customer sees none of it. Somebody who may not see the project or the deal only learns that there is something. The panel shows when Projects or CRM is there.

## Support plans

A plan says how many tickets a month it includes, and can have its own service target. Give it to a customer with a first and last day; a plan of an organisation covers its people. The plan's target comes before the one of the queue, for the priorities it names. The ticket shows the plan and which ticket of the month it is. More tickets are never refused; the report "Use of support plans" shows the extra ones, so you can bill them.

## Questions from customers

Switch on "Customers can ask and answer in the open" in the help desk settings. The help page then gets a list of questions with a search, and anybody can ask or answer with a name. An email address is not needed. It is never shown, and it is only used to say that there is an answer.

- **Nothing shows before you let it through.** New questions and answers wait in "Community questions". "Make public" lets a question and its waiting answers through. Set one answer to Hidden to keep it out.
- An answer that you add yourself is public at once and says that it is from your team.
- Mark one answer as the best and it is shown first. "No more answers" closes a question.
- Whoever asked gets one email for each public answer, with an address that stops these emails.
- While somebody types a question, the page shows public questions that look alike.

## WhatsApp

1. At [developers.facebook.com](https://developers.facebook.com), make a business app with WhatsApp and add your number. It cannot be in use in the normal WhatsApp app.
2. Under Settings, Connections, choose WhatsApp. Enter the phone number ID, a permanent access token, the app secret, and any words as the verify token.
3. Copy the address for messages that the connection shows. At Meta, enter it as the webhook with the same verify token, and subscribe to **messages**.
4. Write to your number from another phone. A ticket appears.

What one person writes goes to their open ticket, and also to one that was solved less than three days ago. After that it is a new ticket. The customer is found by phone number, when only one contact has it.

WhatsApp takes your answer only within 24 hours after the customer wrote last. Later, or when it could not be delivered, a private note on the ticket says so. Voice messages and videos are named, not kept.

**Tested** with a stand-in, not with a live number.
