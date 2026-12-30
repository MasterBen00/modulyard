# 26 Risk and compliance

Know what the company must do, prove it was done, and fix what went wrong.

**Used by:** safety, quality, legal and management teams. **Needs:** 01.

## V1

- [x] Register of licences, permits, insurance and certificates
- [x] Renewal steps, owners, proof and reminders
- [x] List of legal, buyer and company requirements
- [x] Repeating duties with calendar and proof
- [x] Inspection checklists on phones, with photos and offline use
- [x] Incident, accident and near-miss reports
- [x] Investigation, cause and action
- [x] Corrective and preventive actions, with check that they worked
- [x] Risk register with chance, effect, controls and owner
- [x] Internal audits with plan, findings and report
- [x] Reports: overdue duties, open actions, incident trend and risk map

## Full

- [x] Requirement sets as installable packs, which name the expert who checked them
- [x] One piece of proof used for several requirements
- [x] Automatic control checks, such as one person creating and approving a payment: report "Made and approved by one person", over all parts of the app
- [x] Permission review and conflicting duties check
- [x] Supplier and buyer audits
- [x] Private reporting channel with optional anonymity
- [x] Policy exceptions with an end date
- [x] Emergency plans, drills and contact lists
- [x] Safety equipment and chemical register
- [x] Data privacy requests, processing register and breach steps
- [x] Environmental data: energy, water, waste and emissions
- [x] Read-only room for outside auditors: chosen requirements with their proof behind a secret address, until a chosen day, and a list of what they opened
- [x] Management review pack: a report with this period and the one before

### How privacy works

- **Privacy requests**: somebody asks to see, correct or erase their data. The answer is due within one month, as in article 12 of the General Data Protection Regulation (EU 2016/679). Change the day when your country has another rule. It can only be done after someone made sure who is asking and wrote down the answer. To find or erase the data itself, open the contact.
- **Register of personal data**: what the company does with data, why, on which ground, who gets it and how long it is kept (article 30).
- **Data breaches**: the app shows the moment 72 hours after it was noticed (article 33). It cannot be closed before harm is judged and, when harm is possible, the authority was told. A late message needs a reason. When harm is likely, the people have to be told too (article 34).
- The app does not send anything to an authority. Only roles that you allow see these records.

Source: Regulation (EU) 2016/679, https://eur-lex.europa.eu/eli/reg/2016/679/oj

## Must always be true

- Proof keeps its original file, date and person.
- The person who did an action cannot be the only one to confirm it worked.
- An anonymous report stores nothing that identifies the sender without telling them.
- Past audit results do not change when a checklist changes.
- An overdue duty stays visible until finished or formally excused.

This module helps people track duties. It does not decide whether a company obeys the law.

## Explain it

A risk score shows its chance, effect, controls and latest proof.

## Main records

Requirement, Licence, Duty, Proof, Checklist, Inspection, Incident, Investigation, Action, Risk, Control, Audit, Finding.

## How V1 works

- A duty makes one due duty for each time it is due, also for days nobody opened the app. It ends only when it is done, or excused by someone with that right who says why.
- A date such as the 31st does not move after a short month.
- Every inspection copies its questions when it is made. A finished inspection and a reported audit cannot be changed, also not in the database.
- The phone screen at `/inspect` keeps answers and photos on the phone and sends them in order when there is a connection. The newest answer by its time wins, and sending twice counts once.
- Someone other than the person who did an action, or had to do it, confirms that it worked. The database checks this too.
- A checklist can name who puts right what is not good, in how many days, and which course they take. A finished inspection then makes one action with everything that was not good. That action needs a proof, and ends only after the course is finished and someone else confirmed it. Giving a course needs the right to add learners. If the course cannot be started that day, the action is made without it.
- Who was hurt is shown only to people with the right to see injuries. Everyone can report an incident, and sees their own.
- A score is chance times effect. The limits of the levels are a setting, and earlier scores keep the level they had.

Limits: proof cannot be removed, so check a file before adding it. No legal rules are in use before you add them yourself. Opening the phone screen without a connection needs https.

## Sets of requirements

Under "Sets of requirements" you add many requirements at once from a file, together with duties that come back. "Make a set" writes such a file from your own requirements, so an expert can write one set for many companies.

- A newer version of a set shows first what is new, changed or gone. Words that you changed yourself stay, and changed rules go back to "Not checked yet". Nothing is removed by itself.
- The file names the expert who checked it. The app cannot prove that this is true.
- One set comes with the app: the main duties of the General Data Protection Regulation (EU) 2016/679, in our own short words. **No expert has checked it**, and it is not legal advice. Source: https://eur-lex.europa.eu/eli/reg/2016/679/oj

## Rights that should not be together

This report names people whose roles let them do two things that two people should do, such as making up a bill and paying it. The pairs are fixed in `Rights.java`. Owners can do everything and are only listed.

## Private reports

Turn the page on in the risk settings, and give people its address. Anybody can report something there, with or without a name. They get a code once, and use it to read answers and write more. Only a scrambled form of the code is kept, so a lost code cannot be found again.

The app does not keep the network address or the account of the sender, and the web server that comes with it writes no log for these pages. The time of a report is kept. A company network, a proxy in front of the app or the person's own device may still show who opened the page, and the page says so.

Only owners can read the reports at first, not managers. Give the right to one or two people you trust. If a report may be about an owner, use somebody outside the company as well. Some countries have their own rules for such channels, for example about how fast to answer.
## Sales transaction holds

A staff member who can create transaction holds can open a draft sales order and choose **Add transaction hold**. Record why confirmation must wait. Sales can confirm after the hold is released or after another person approves an exception linked to that hold. Exceptions apply through their stated end date. A confirmation that uses an exception is recorded on both the order and the exception.
