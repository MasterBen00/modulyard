# 23 Property

Manage homes, offices, markets and apartment buildings.

**Used by:** owners, managers, residents, guards. **Needs:** 01.

## V1

- [x] Properties, buildings, floors, units, parking and shared areas
- [x] Owners, tenants, residents and ownership shares
- [x] Vacancy list and enquiries
- [x] Leases with dates, rent, deposit, notice and yearly increase
- [x] Rent and service charge bills
- [x] Shared cost rules by unit, size, person or meter
- [x] Meter readings and utility bills
- [x] Payments, overdue list and reminders
- [x] Repair requests with photos and progress
- [x] Move-in and move-out checks
- [x] Notices to residents
- [x] Visitor approval and gate log
- [x] Reports: occupancy, income, overdue, expenses and lease expiry

### How it works

- **Units** belong to a property and maybe a building. The shares of their owners have to be 100 together, and the database checks it.
- **Leases**: a unit has one lease at a time. The database refuses a second one, also when two people click at once. A running lease is not changed like a form: notice, a new end, a new rent or other fees are steps with a reason. A fee can change, end or be added from a day on, and what was charged for later periods is corrected.
- **Rent and fees** are charged once for each period, by day when a period is not complete. When the end or the rent changes, the app adds a correction and never changes what was charged. The yearly increase is added by itself.
- **Shared costs** need a receipt, a photo of it or the bill of the supplier before they are approved. The rule divides them by unit, size, people or meter. When somebody moved in or out in between, each pays for their own days, and the owner for the empty ones if the rule says so. People are counted day by day, and what a meter counted is divided by the days. Rounding goes to those who lost most by it, so the parts are exactly the cost. The tenant pays when the lease says so, else the owners by their shares. A unit where nobody can pay is an error, not a silent gap.
- **Meters** count from the last reading, with price steps and a fixed fee. A replaced meter starts at its own first value.
- **Bills**: everything that is not on an invoice yet waits on the page Rent and bills. The morning can make the invoices by itself when the settings say so. The email shows each amount and how shared costs were divided.
- **Deposits** are booked as money owed to the tenant. Keeping part needs a reason and an open invoice.
- **Repairs** tell the person who reported them when they are planned and done. **Checks** at move-out start with what was written at move-in.
- **Gate**: a visitor comes in only after a yes. The resident can answer from an email.

Limits: reminders for unpaid invoices are those of accounting. Residents and owners see their home, visitors, notices, repairs, hall bookings and what they own in the customer portal, once you give their contact access. Repairs can be reported with a photo. Owners also vote on open meetings there, for their own units.

## Full

- [x] Resident, owner and guard phone screens: residents and owners use the customer portal, the guard the page Gate
- [x] Open accounts: residents see the expenses behind their charge
- [x] Owner statements (the payout itself is a bill in accounting)
- [x] Meetings of the owners with proposals, votes and minutes
- [x] Building committee with its own members, their tasks and time
- [x] Long-term repair plan and what to save for it each year
- [x] Property sales: units, booking, instalments, handover, transfer and cancelling
- [x] Agents and commission: months of rent, a percent or a fixed amount, which becomes a draft bill
- [x] Shared hall and facility booking
- [x] Generator, lift, cleaning and guard schedules
- [x] Parcel desk, vehicle passes and lost property
- [x] Hostel and shared room beds: each bed has its own lease, and the meter of the room is divided by days
- [x] Shop rent based on sales: set the percent and the sales without it on the lease, enter what the shop sold, and charge it. For "the fixed rent or 5% of sales, whichever is more", set the free sales to the rent divided by 5%
- [ ] Door and gate device connectors
- [ ] Tenant screening, only where legal and with consent

### How the front desk works

- **Parcels**: when one is added, the people of the unit get an email. It is given out only with the name of who takes it. After five days the morning check lists it.
- **Vehicle passes** belong to a unit. The page Gate finds them with a part of the number plate, and says when a pass is over. A vehicle has one pass at a time.
- **Halls** have opening times, a price for each booking or hour, and a most number of people. A booking is asked first and then confirmed. The database refuses two confirmed bookings at one time. "Charge the price" puts it on the next bill of the person, and cancelling takes the charge back.
- **Regular work** such as a lift service has a rhythm. "Done" moves it to the next day of that rhythm. The person who sees to it is reminded on the day, and once a week while it is late.

Residents ask for a hall in the portal, and staff can also write it down.

### How statements and the long-term plan work

- **Statement for an owner** lists each unit of one owner: the rent, how much of it was really paid, the repairs in the unit and your own fee as a percent of the paid rent. Everything is by the share of the owner. Rent that was not paid is never in the sum for the owner. Print it or save it as a file, and add the payout as a bill in accounting.
- **Long-term plan** holds large work such as a roof or a lift, with the year, the cost today and how often it comes back. "Done this year" moves it to its next year.
- **What to save for large work** gives one equal amount for every year, just large enough that the fund is never empty. Work that is late counts for this year. Set how much prices rise each year yourself.

## Must always be true

- A unit has no overlapping leases, except shared rooms with separate beds.
- Shares of a cost add up exactly to the original cost.
- Deposits are money owed to tenants, not income.
- Residents see their own bills and approved shared expenses only.
- Each person's vote is counted once.

Lease, deposit and eviction rules differ by place and need legal review.

## Explain it

A service charge opens to each expense, receipt, approval and sharing rule.

## Main records

Property, Unit, Ownership, Lease, Charge rule, Shared cost, Meter reading, Resident, Visitor, Inspection, Proposal, Vote.

## Owners' meetings

Every unit with an owner has one vote. Several owners of a unit split it by their shares. Shared areas have no vote. A question passes only when enough of the units voted and it got what it needs: more yes than no, two thirds of the yes and no votes, or a yes from every unit. Owners vote themselves in the portal or with the link in their email until the meeting is closed. When a unit has several owners, each votes for their own share. Staff can still write votes down, also for people who sent somebody else. The rules of the building or the country may ask for something else, so check them first. After the meeting is closed, its votes stay as they were.
## Building close

Open a building and choose the month to reconcile. The close shows gross rent invoiced, receipt allocations to rent, unpaid rent through month end, opening and closing tenant deposits, and the building's share of common charges. Use the invoice, lease and shared-cost links to review the sources.

Owner payout figures use the ownership shares on record, allocated rent receipts for the month, completed unit repair costs and the management fee entered by the preparer. Mixed rent and other charges on the same invoice share settlements in proportion to their amounts. After the month ends, a Property manager prepares the reconciliation and an Accountant approves it. Changes to the source figures before approval require preparing it again. Approval freezes the review and authorizes the payout for processing in Accounting.
