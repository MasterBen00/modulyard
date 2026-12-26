# 13 Assets and maintenance

Look after buildings, vehicles, machines and equipment for their whole life.

**Used by:** maintenance, administration, accounts. **Needs:** 01, 02.

## V1

- [x] Asset register with category, serial, place, value, supplier and warranty
- [x] Parent assets and parts
- [x] QR labels and phone lookup
- [x] Give, return and transfer assets, with condition and signature
- [x] Breakdown requests with photos and priority
- [x] Maintenance by date, meter reading or either one
- [x] Work orders with checklist, labour, parts, cost and downtime
- [x] Warranty check before paid repair
- [x] Physical audit by scanning
- [x] Depreciation schedules by common methods
- [x] Sale and disposal
- [x] Reports: value, location, cost, downtime and overdue work

## Full

- [x] Several depreciation books, for company and tax use
- [x] Assets under construction, improvements, loss in value and revaluation, in the way of IAS 16 and IAS 36. Making good an earlier loss is not limited to what the asset would be worth without it, so check that yourself
- [x] Fleet: drivers, fuel, trips, licences, insurance, fines and accidents
- [x] Company-used buildings: rooms and work places, meters with a warning when too much is used, checks that come back, and the end of the rent. Leasing to others is in module 23
- [x] Spare part planning
- [x] Contractor visits and work permits
- [x] Sensor readings and condition alerts, with a breakdown report when a value leaves its normal range
- [x] Failure causes, time between failures and repair time
- [x] Repair or replace comparison
- [x] Tool room lending
- [x] Safety checks and stop-use lock
- [x] Offline technician screens: checks, hours, parts, photos and finishing, sent when the connection is back

## Must always be true

- An asset has one holder and place at a time.
- Depreciation never passes the allowed amount.
- A disposed asset cannot be assigned or depreciated.
- One due maintenance event creates one work order.
- Meter readings cannot go backwards without a recorded reset.

## Explain it

Asset value shows purchase, improvements and each depreciation entry.

## Main records

Asset, Assignment, Meter, Maintenance plan, Work order, Checklist, Depreciation schedule, Vehicle, Inspection, Disposal.

## How V1 works

**Who has it.** Each asset has one open hand-over, and the database allows no second one. A new hand-over closes the one before it, so the list of hand-overs is the history. A holder is someone in the company or a contact, so this needs no HR. A part has no holder of its own: it is wherever its asset is.

**Labels.** The QR picture holds the address of the asset in your own app, `/asset/find/<number>`. It is drawn in the browser by our own code. Pages begin with `/asset/`, because the web server keeps `/assets/` for the app's files.

**Value.** A value comes from a line of a posted supplier bill, or is an opening value with the account it was in until now. Each asset loses value in one of three ways:

- The same amount each month. The last month takes what rounding left.
- A yearly % of what is left. It changes to equal amounts once those are higher, so it ends in time.
- By use. The month's use on the meter, out of the use in its whole life.

The first month counts in full or by days. It always stops exactly at the value at the end. The company enters its own rates; we suggest none.

After each month the daily job posts one entry for each asset. Closed months stop it and someone is told. **Post depreciation** can then put those months on an open day. The newest change can be undone, which posts a reversing entry. The report **Register and books** shows any difference, and a watch warns about it.

**Leaving.** Selling or disposing first posts the value lost until then, then the gain or loss. With "by days" the last month counts in part, otherwise not at all. When there is an invoice for the sale, choose the income account of its line as the place the money went to.

**Maintenance.** A plan is due by date, by meter, or by whichever comes first. Each time has a number, and the database allows one work order for each. The next time starts when the work order is finished or cancelled. A meter keeps its total use through a reset, so a new counter does not disturb plans or depreciation.

**Work orders.** Hours, parts and outside costs show what an asset costs to keep. They are figures to manage by and are not posted, because wages and bills are in the books already. With the stock module, parts leave the stock when the work is finished, and their cost moves to repairs. Without it, they count at the cost in the catalogue.

**Audits.** Assets that someone handed over after the count are left alone by the correction. A missing asset loses its place and is marked as not found until someone hands it over again.

## Work permits

A permit names the dangers and what has to be in place. It can be approved only when everything is in place, and not by the person in charge of the work. A work order that needs a permit starts only while an approved one holds.
