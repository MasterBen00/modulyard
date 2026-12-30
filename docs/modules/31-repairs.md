# 31 Repair shop

Intake at the counter, a board, prices that customers accept on their phone, parts from the stock, the clock, tests, warranty, things you lend, and a page for every repair. For shops that repair phones, computers, bicycles, cars, appliances or anything else that people bring.

**Used by:** the counter, technicians, the workshop manager, accountants and customers. **Needs:** 01, 02. Works with stock (03) and purchasing (04).

The [help desk](09-helpdesk.md) has a small repair case for companies that repair now and then what they sold. This module is for a shop that lives from repairs. Use one of the two.

## What it does

- [x] The counter finds a customer by name, phone, email, serial number or number plate, with everything they own
- [x] Intake in one form: what it is, what is wrong, what came with it, how it looks, photos, a promise and a signature
- [x] Your own kinds of things, each with its own list of checks and what often comes with it
- [x] A price list with work, minutes, warranty and parts for each repair, also for one model only
- [x] Labels with a QR picture for the thing and for each part that came with it
- [x] A board from "Asked for" to "Ready": drag a card, or choose the place on it. It shows what is late and what waits
- [x] The price goes out by email. The customer says yes or no on their phone, chooses extras, or the counter writes it down
- [x] Nothing is repaired for more than the customer agreed to, or than the amount they allowed at the counter
- [x] A fee for looking at it when the customer says no, if you want one
- [x] Parts leave the stock when they are taken and go back when they are not used, with batch and serial numbers
- [x] A list of missing parts for all repairs, with one press to order them, and a word to the technician when they are here
- [x] A clock for each technician, next to the time that was planned
- [x] Tests before and after, which the customer sees too
- [x] Messages in both directions, notes only for you, and photos you show or hide
- [x] Things you lend while a repair runs, which come back before the repair is given back
- [x] Payments ahead, by card on the page or at the counter, and the invoice when it is given back
- [x] Warranty on your own work. What comes back in time is a repair the customer does not pay
- [x] The history of every thing, distance or hours, and the day of its next service
- [x] A page for customers with your prices, a form to ask for a repair, and a way to find a repair by its number
- [x] Reminders to collect, to answer a price and for the next service, if you turn them on
- [x] Stars from customers
- [x] Begin with five kinds of things and 31 usual repairs; you write the prices
- [x] Reports: by kind, most common repairs, technicians, answers to prices, parts used, repairs that came back, waiting for customers, services to come

## Must always be true

- One thing has at most one open repair, and a serial number belongs to one thing of a kind.
- The bench cannot go on, and a repair cannot be ready, while the price is above what was agreed.
- A price the customer sees was sent by you. What somebody is still typing is not shown.
- A repair is ready only when all its parts were taken from the stock.
- The charges of a repair are on its bill once, also when it is opened again and finished again.
- The code to open a phone or a computer is not in any list, export, print or history, and it is erased when the thing is given back.
- Nobody has two running clocks.

## Start in ten minutes

1. **Repair shop settings**: press **Add them** for the usual kinds and repairs, and write your terms.
2. **Price list**: a price for each repair, and the parts it needs from the catalogue. Tick **Shown on the page** when customers may see it.
3. With the stock module, choose the warehouse the parts come from.
4. **Take something in**: look for the customer, choose what it is, and print the label.
5. Turn on the page for customers and put its address on your website and your door.

The counter works on **Take something in** and **Waiting for customers**, technicians on the **Board** and on **Missing parts**.

## How it works

- **The way of a repair.** Asked for, Came in, We look at it, Waits for an answer, Can begin, Waits for parts, On the bench, Being tested, Ready, Given back. Leave out what you do not need. Starting the clock moves a card by itself.
- **The price** is the sum of the lines, with tax. Lines come from the price list or are typed. An extra counts only when the customer chooses it.
- **When you add work after a yes**, the new total needs a new yes. The page and the counter work the same way.
- **When it is ready**, the clock stops, missing parts are taken, the price goes on the bill and the customer gets an email. **Open it again** takes the charges back.
- **Warranty.** The days on the repair come first, then the longest of the repairs from the price list, then those of the kind, then your usual ones. Press **It came back** on the old repair, and the new one knows who pays.
- **Warranty of the maker.** The customer pays nothing, and the repair keeps what it is worth. Bill the maker with an invoice of your own.
- **The page of a repair** has a secret address and works without a password. When it gets into wrong hands, make a new one.
- **Not collected.** What you may do with it depends on your country and your terms. **They leave it with us** ends the repair; the bill stays.

Limits: Modulyard does not check a serial number against lists of stolen phones, does not read the fault memory of a car, and does not order from the catalogue of a parts maker by itself. A connection for that is your own work; see [Extending Modulyard](../guide/3-extend.md). Emails need your own mail account, and card payments your own payment account. Messages about the price and about a repair that is ready also go to phones when you tick that in the settings and have connected a [text service](21-connections.md).

## Main records

Repair, Thing of a customer, Lent to a customer, Time on a repair, Price for a repair, Kind of thing, Thing we lend.
