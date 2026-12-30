# 41 Storage for others

A plan of all rooms, contracts signed online, rent that bills itself, deposits, access codes for the gate, late payers one step at a time, and boxes that you keep for others. For self storage houses, container yards, archives, and places for boats and caravans.

**Used by:** the front desk, the caretaker, the store manager, accountants and the people who rent. **Needs:** 01 and 02.

## What it does

- [x] Houses with floors and rooms: size, area, price, deposit, and features such as heated or drive-up
- [x] A plan of each floor in colours: free, reserved, rented, leaving soon, access blocked and out of use, for any day
- [x] Rooms, containers, archives, boat spaces and caravan spaces
- [x] Renting on your own page: choose a size and a day, sign, and pay or confirm by mail
- [x] A room is kept for a short time while somebody pays, and is free again when they do not
- [x] Renting at the desk with one form, also with a discount for the first months
- [x] Rent each month, each quarter or each year in advance. The first and the last month are paid by days
- [x] Cover for the goods as a part of their worth
- [x] Bills made and sent by themselves on the first of the month
- [x] A deposit that is kept apart in the books, used for the last bills, and given back
- [x] A new price with a mail to the customer, as many days ahead as you promise
- [x] Moving to another room, giving notice, and a check of the room at the end
- [x] A code for the gate for each customer, and one for a second person
- [x] A signed address that the controller of your gate asks before it opens, with your hours and a list of who came
- [x] Late payers: a reminder, a fee, access blocked, a last warning. The days are yours to choose
- [x] What the law asks after that is done by a person, with the day and the proof written down
- [x] Boxes that you keep: place in the store, price for each box, labels with a QR picture
- [x] Customers ask for boxes back, or to destroy them, and get a certificate
- [x] A page for each customer: code, bills, paying, boxes, second person and notice
- [x] A waiting list that writes to the next person when their size is free
- [x] Rounds: each room of a floor becomes a task for the caretaker
- [x] Reports: how full each house is, rents today and on the list, late payers, moves, how long people stay, and kept boxes

## Must always be true

- Two people never have the same room on the same day, also when both press the button at the same moment.
- A month is billed once, whatever happens to the run.
- A deposit is not income. It is owed to the customer until it is used or given back.
- When a late bill is paid, the code works again at once.
- The app never clears a room or sells goods by itself.
- The gate believes a question only once, only with the right signature, and only within a few minutes.
- A code works only at its own house, and only while the contract runs.
- The page for renting never shows who has a room.
- A price goes up only after the days that you promised.

## Start in ten minutes

1. **Houses**: add your house with its address, hours, terms, and the days for notice, reminders and blocking.
2. **Floors** and **Rooms**: add each room with its size, price and deposit. The row and the column say where it is on the plan.
3. Open **Plan of the rooms**, click a free room, and rent it to a customer.
4. Open the contract. The bill, the code and the address of the customer's own page are there.
5. Turn on **Offer rooms online** in the house, and put the address of the page on your website.
6. For payment before a room is given, connect a payment service and turn on **Require payment online**.

## How it works

- **The first bill** has the days that are left in the month, the deposit, and cover when it was chosen.
- **What a customer pays** goes to the oldest bill first. What is over fills the deposit.
- **Late payers.** Every morning the app looks at bills past their day. It writes a reminder, adds the fee, blocks the code and sends the last warning, each on the day you set in the house. It stops there. **Keep the goods as security** and **Allow clearing the room** are buttons for a person, and ask how the customer was told.
- **Leaving.** The customer or the desk gives notice. On the last day, press **Check the room and end**, and write down what has to be paid. It is taken from the deposit, and the accountant gives back the rest.
- **The gate.** The page of a house shows an address and a key. The controller sends a POST with the code, the time in seconds, a new random UUID, and a signature: HMAC-SHA256 with the key over `code.time.uuid`, written in hex. The answer is `{"open": true}` or a reason. Ask the maker of your controller to send this, or put a small program between.

```json
{ "code": "12345678", "at": "1798700000", "nonce": "3f0c0f4e-6c1b-4f0e-9a55-0d6f7d3a2b11", "signature": "9b1f…" }
```

- **Hours.** When a house opens and closes at the same time, such as 00:00 and 00:00, it is open day and night.
- **A lost phone.** Press **New code**. The old one stops at once.

Limits: no gate or lock of a certain maker is built in, the app does not take money by direct debit, and it does not auction goods. Cover is a line on your bill and not an insurance policy, so ask your insurer what you may offer. Laws about late payers and about the goods of others differ, so ask somebody who knows yours before you block access or clear a room.

## Main records

House, Floor, Room, Storage contract, Bill run, Kept goods, Order from store, Waiting customer, Room task.
