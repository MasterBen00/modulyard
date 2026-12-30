# 22 Rental

Rent out equipment, vehicles, clothes or spaces, and get them back in good condition.

**Used by:** rental desk, yard staff, customers. **Needs:** 01.

## V1

- [x] Rental items as single units or counted stock
- [x] Prices by hour, day, week, month and season
- [x] Availability calendar with preparation time
- [x] Quote, reservation and rental contract
- [x] Kits and accessories
- [x] Deposit held, returned or partly kept with a reason
- [x] Customer documents and approval rules
- [x] Handover and return checklists with photos and signature
- [x] Extend, shorten, swap and early return
- [x] Late fees with limits
- [x] Damage, missing parts and repair charges
- [x] Block items for maintenance
- [x] Reports: use, income per item, late returns and damage

### How it works

- **Items** are single units with their own number, counted pieces, or kits of both. What belongs to an item can go along for free.
- **Price**: a price list has prices for an hour, day, week and month, and other prices for a season. The app finds the cheapest mix that covers the time, and shows each part.
- **Reserving** takes the units, with the time to clean them after the return. The database itself refuses a second promise, also when two people click at once. A block for service works the same way.
- **Papers**: an item can ask for papers, such as a driving licence. Until they are accepted, and valid to the last day, the rental waits. Someone with the right can approve it without them, and the history says so.
- **Signing** keeps the contract page, its fingerprint and the price rules. Later changes of the price list do not touch it. The quote can be sent by email, and the customer accepts it through a private link.
- **Handover and return** ask the points to look at, photos where the item needs them, and a signature. Sending twice counts once. Part of a rental can come back earlier.
- **Money**: every reason is one charge with its calculation: rent, longer, shorter, early, late, swap, damage. A correction is a charge too. An invoice takes all that is not on one yet; below zero it is a credit note.
- **Deposit** is booked as money owed to the customer. Keeping part needs a reason and a charge to pay. A rental closes when all is on invoices, no damage case is open, and no deposit is held.
- **Damage** needs a reason, an amount, and a photo or another proof before it is charged. The unit goes on repair by itself.

Limits: a signature is a drawing, not a certified electronic signature. A customer who is late keeps the unit in the books, but the next rental is not moved by itself: the morning list warns, and the desk swaps the unit. Photos taken on a real phone were not tested.

## Full

- [x] Online rental with live availability
- [x] Several branches, one-way rental and transfers
- [x] Meter, distance and fuel charges
- [x] Damage cover options
- [x] Hire from another company when stock is short: the pieces join your own for those days, and their cost counts for the item
- [x] Long rentals with regular billing: each month ahead, as a draft invoice that is made in the morning
- [x] Rent-to-own: a price to keep the item, and the part of the rent that counts for it
- [x] Operator or driver supplied with the item
- [x] Price suggestions from demand: a report with an idea for each price list
- [x] Phone scanning for bulk handover
- [x] Before and after photo comparison, confirmed by a person
- [x] Profit over the life of each item

## How profit works

Enter what you paid on the item or the unit, and add repairs and parts under **Costs of items**. The report **Profit of each item** shows what each one earned, less its costs, and how much of its price has come back.

### How damage cover works

Set up covers with a price, as a percent of the rent, and the most a customer pays for each damage. Choose one on the quote. It stands on the contract with its rules, and it grows and shrinks with the rent when the end changes. Changing a cover later changes no contract that has it already.

When a damage case is charged, the customer pays at most the agreed amount, and the calculation shows the part the cover pays. Lost and stolen things count only when the cover says so. Tick **The cover does not count** when the customer broke its rules. This is a promise of your own company, not an insurance: whether you may sell it, and how, depends on the law of your country.

## Must always be true

- A unit is never promised to two customers for the same time.
- Deposit returned plus deposit kept equals deposit received.
- A charge for damage needs a reason and proof.
- An item on repair or safety hold cannot be handed over.
- The contract keeps the price and rules agreed at signing.

## Explain it

The final bill shows each period, rate, extension, late hour and deduction.

## Main records

Rental item, Rental unit, Rate, Reservation, Contract, Handover, Return, Condition report, Deposit entry, Damage case.

## Meter and fuel

A rental item of single units can have a meter (kilometres, miles or machine hours) with a free amount for each day and a price for each one more, and a price for each missing eighth of the tank. The prices go into the contract and onto its paper, so a later change does not touch signed contracts. At handover and return staff write down what the unit shows. The free amount counts for all days they pay for together, late days too. After a swap the distance of both units counts as one. A charge from a wrong reading can be taken back like a late fee. Nothing is charged for something that never came back, because nobody can read its meter.

### How online rental works

Switch the page on under **Rental settings**, and tick "Customers can ask for it online" on each item to show. The settings show the address of the page, for a link on your website.

Customers choose their days and see the price, the deposit, the papers they need and how many are free. They enter a name and email, and get a quote by email. Accepting it there keeps the place, like any other quote. So an invented email address never blocks an item. Two people may ask for the last one: whoever accepts first gets it, and the other is told that it is gone.

Items without a price for the chosen days are left out. The page shows no unit numbers and nothing about other customers. The deposit and the rent are paid as with every rental, not on this page.

### How scanning works

Press **Scan** when you hand over or take back, and scan the labels one after the other: with a scanner, the phone's camera where the browser can, or by typing. A label may hold the number or the serial number of the unit. Each scan ticks one thing off.

- **Handing over:** if somebody took another one of the same kind from the shelf, one press puts that one on the rental instead.
- **Taking back:** once you scan, only scanned things are taken back. Tick the others by hand if they came too.
- Counted pieces, such as chairs, have no labels of their own. Enter them as before.

**Scan** on the rental calendar opens the rental that has a thing now, or gets it next.

### How branches work

Say on each unit in which branch it stands. From then on a rental that starts in a branch takes only units that are there at that time. Companies that leave the branch of their units empty notice nothing of this.

- **One-way rental:** choose "Brought back to another branch" on the rental. It needs a price under **One-way prices**, which counts for each unit or kit and is charged when the customer signs. A price of 0 is fine.
- **Afterwards** the unit stands in the other branch, so later rentals start there. A unit that is promised in a branch is not sent away before that.
- **Moves:** add **Blocked days** with "Moves to this branch meanwhile". When you end the block, the unit stands there. Ending it before its first day calls the move off.
- **Taking back** asks where it was brought back. Another branch than agreed changes the price by the difference, when there is a one-way price for it.
- The alerts tell you when a rental starts within 14 days and its unit will be somewhere else, for example because an earlier one-way rental was cancelled.
- The online page asks where to pick up and where to bring back.

Counted pieces, such as chairs, are not divided over branches. Make an item for each branch when you need that.

### Recover a shortage

The Rental manager can open **Compare recovery options** on a quote for one individually tracked unit. It shows units at pickup, units that can move from another branch, compatible substitutes and available units on agreed supplier hires. Set the same **Compatible substitute group** on items staff can swap for one another. Choosing a substitute updates the price and deposit on the quote for review before reservation. If there is no usable supplier hire yet, **Record supplier quote** opens a draft for the required days.

An internal transfer cost can be entered under **One-way prices**. The branch move reserves the preceding local calendar day and the booking holds the actual rental window, including preparation time. The cost comparison uses the quoted rent and the known transfer cost or a supplier hire's cost divided by the agreed quantity. It leaves an unknown cost blank.

The Workshop confirms arrival on the transfer record on or after the move date. The unit must have returned to its departure branch. Counter staff can see transfer status on the rental and can hand over only after the unit has arrived.
