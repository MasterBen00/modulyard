# 15 Marketing

Reach the right people, with permission, and see what worked.

**Used by:** marketing teams. **Needs:** 01.

## V1

- [x] Audiences from filters, updated live or fixed
- [x] Permission records and preference page
- [x] Email designer with blocks, templates and personal fields
- [x] Test send, link check and preview
- [x] Schedule, sending speed and time zone
- [x] Bounce, complaint and unsubscribe handling
- [x] Forms and simple landing pages
- [x] Tracked links and campaign source
- [x] A/B test for subject and content
- [x] Campaign cost, leads and results
- [x] Reports: delivered, clicked, replied, left and income linked

## Full

- [x] Customer journeys with waits, conditions, branches and goals
- [x] Text campaigns (SMS) through the connected service, with a permission of their own
- [x] Loyalty: points, levels, rewards and expiry (kept with the till, in Point of sale)
- [x] Referral codes with misuse checks
- [x] Coupons shared with Sales and Point of sale: an offer code from Sales works on orders, on the website and at the till
- [x] Events: registration, tickets, check-in and follow-up
- [x] Surveys and customer score
- [x] Social post calendar with approval: words for each network, ready to copy. Posting itself is done by hand until a network is connected
- [x] Limits on how often one person is contacted
- [x] Several ways to credit a sale to campaigns: used last, used first, shared evenly, or newer ones more
- [x] Group without a campaign, to measure its real effect
- [x] Campaign approval by another person
- [x] Brand assets: logos, colours, letters and pictures with their rules and licence, and a warning before it ends
- [x] Product suggestions: what is often bought together, from invoices and till sales, on the item and in the store. Products chosen by hand come first

## Text campaigns

Connect a service for texts first (Settings, Connections). Then write down who said yes under **Text permissions**: a yes to email does not count for texts. A text campaign has an audience and up to 400 characters. The panel shows the whole text as people read it, how many texts the service counts for it, and who gets it.

- The name of your company and an address to stop are added to every text. Only the button on that page stops the texts, because programs that check links open them too. Somebody who left can only come back there, by themselves.
- Each number gets one copy, also when several contacts share it. Everybody who is left out is listed with the reason.
- The quiet hours, the speed, the most messages for one person in seven days and the approval by another person come from the marketing settings. The most for one person is counted for mails and for texts apart.
- "Handed to the service" means the service of your choice has it or will get it in a moment. Whether it reached the phone is shown in that service.

**Limits.** WhatsApp only lets companies start a talk with words that WhatsApp approved before, so it is used for answers and reminders and not for campaigns. Notifications in the browser go to people of the company, not to customers.

## Surveys

Open a survey, copy its address and put it in a campaign, on a receipt or on a poster. Questions can be 0 to 10, stars, yes or no, one of your own choices, or text. The **customer score** of a 0 to 10 question is the share of people who say 9 or 10, less the share of those who say 0 to 6. Who answered is not kept, only the day, so nobody can look it up later. This also means that one person can answer more than once.

## Events

- People register on the event's page and get a ticket by mail, with a QR code. Tickets are free: for paid ones, sell them as an item in the store or as a course.
- When the seats are gone, others join a waiting list. A free seat goes to whoever waits longest, by itself.
- Guests hear by mail of a new time or place, of a cancelled event, and the day before. Who came can get a thank you mail the morning after, with a survey.
- At the door, open the event and scan the tickets, or press **Came** beside a name. A ticket works once.
- Registering is no permission for campaigns. These mails are only about the event itself.

### How approval and the compared group work

- **Approval** is a setting. With it on, a campaign starts only after a person with the right to approve said yes, and the same person cannot also start it. Any change to the campaign or its email needs a new yes.
- **Part of the people who get nothing**: write a percent on the campaign, at most 50. These people are chosen at random when it starts, and the page "who and why" names them. The report **What campaigns really bring** compares what both groups bought in the 30 days after. With small groups a difference can be chance.

## Must always be true

- Nobody is contacted on a channel they did not allow or have left.
- One person receives one copy of a campaign.
- Unsubscribing works without login and takes effect before the next send.
- Loyalty points equal their earning and spending history.

## Honest numbers

Mail apps can open messages automatically, so open rate is shown as an estimate and never used alone to pick a winner.

## Explain it

Every recipient shows why they were included or left out.

## Main records

Audience, Consent, Campaign, Message, Delivery result, Journey, Form, Tracked link, Loyalty account, Point entry, Referral.

## How V1 works

**Permission first.** A permission belongs to an email address and keeps who, how, when, the exact words and where. Staff write one down, or a person ticks the box in a form and then presses a button on the page behind a confirmation mail. The proof only grows: nothing in it can be changed. Every campaign mail has a link to a page without sign-in, where a person stops all mail or chooses topics. Opening that page changes nothing, because programs that check mail open links too. Mail programs can also show their own stop button (RFC 8058). Staff can stop mail for somebody, but only the person can start it again after leaving.

**One copy each.** When a campaign starts, everybody in the audience gets a line that says why they are included or left out. The database accepts one mail for each address in a campaign, also when two contacts share it. Just before each mail goes out, the permission is checked again. A mail is marked as being sent before it is handed over. If the app stops at that moment, the mail shows "Not sure" and is never sent again, as nobody knows if it arrived.

**Speed.** The marketing settings give the most mails in an hour for the company, and a campaign can have a lower number. Mail is spread over the hour and waits during quiet hours. A planned moment is in the company's time zone. A campaign pauses by itself when too much mail comes back or the mail server cannot be reached, and its owner is told.

**Links.** Before sending, links are checked for how they are written: only `https://`, `http://` and `mailto:`. The server never opens them, so a link cannot be used to reach something inside your network. Send yourself a test and press them. Links in a mail go through this app to the address that was stored, never to one from the request.

**Numbers.** A click counts once for each person. Not counted are known programs, a press within 10 seconds after sending, and three links pressed within 3 seconds. Opens are an estimate and never choose the winner of a test. With an equal number of clicks a person chooses. Income is the invoices without tax (with Accounting) or else the won deals (with CRM) of people who pressed a link or filled in a form of the campaign at most 30 days before. The last campaign counts. Only people who may see all those records see it.

**Without other modules.** Marketing needs only Contacts. With CRM, a form can make a lead. CRM's own list of people who want no more emails is a separate one: marketing does not read it, and only its own permissions count.

## Connecting your mail provider

Campaigns go out through the mail server of the app. For real campaigns, connect a mail provider that allows them, set up SPF, DKIM and DMARC for your domain with their help, and use their limit as the speed in the marketing settings.

Mail that comes back later, complaints and answers must be handed in, or the app does not know about them:

1. Make a role with only the permission "Hand in bounces, complaints and replies", and an API key with that role.
2. Let the provider, or a small script beside it, send events to `/api/m/marketing/results` with the header `Authorization: Bearer <key>`:

```
[{"id": "event-1", "messageId": "<the Message-ID of our mail>", "email": "ada@example.com", "kind": "BOUNCE", "permanent": true, "detail": "No such mailbox"}]
```

`kind` is `BOUNCE`, `COMPLAINT` or `REPLY`. The `id` makes it harmless to send an event twice. Without `messageId` the newest mail to that address is meant.

Or send the message as it arrived. Standard delivery reports, complaint reports and answers are understood:

```
curl --data-binary @report.eml -H "Content-Type: message/rfc822" -H "Authorization: Bearer $KEY" https://your-address/api/m/marketing/incoming
```

A permanent bounce or a complaint blocks the address for every campaign. The text of an answer is not kept, only that somebody answered.

## How often one person gets mail

Marketing settings can limit the campaign mails one person gets in 7 days. Whoever got that many already is left out of a campaign, and the results say so.

## Journeys

A journey takes each person of an audience through steps, one after the other: send a mail, wait, ask a question, tell a colleague, or end.

1. Make a campaign for each mail, tick "Only used in journeys", choose a topic and design the mail. It needs no audience.
2. Make a journey. Choose who takes part, and write the steps in order.
3. Press Start. It makes the mails ready too.

- **A question** looks at the last mail (clicked, answered, or opened, which is only a guess) or at an audience, such as "customers with the tag VIP". Yes goes on to the next step. For no, write the name of the step to go to.
- Steps only lead forward, so nobody goes in circles. Everybody takes part once in each journey, and gets each mail once.
- **The goal** is an audience too. Whoever is in it, for example because they bought something, gets nothing more from this journey.
- New people are let in once an hour. Tick "Only people who come into this audience after the start" to leave out those who are there already.
- Consent, topics, quiet hours, mails a week and returned mail work as for every campaign. A mail that is not allowed is left out, and the person goes on. Whoever says no to all mail leaves the journey.
- Under **People** on a journey, check the latest mail state beside a person. A skipped or failed message includes its reason. The person's step status also shows whether they continued through the journey.
- To change a running journey, pause it. Everybody waits where they are. Whoever stood at a step that you took out leaves the journey.
- When the campaign of a step was stopped, the journey pauses by itself and tells its owner.
## Campaign contribution

Set a holdout percentage to compare people who were sent the campaign with eligible people who received no message. Existing consent and opt-out rules apply before this selection. **Campaign contribution** reports posted invoices and credits excluding tax for each group during the first 30 days. The report estimates product cost from current item costs and pack sizes. It shows estimated margin and contribution after campaign spend only when the viewer has cost access and the invoice lines have costs.
