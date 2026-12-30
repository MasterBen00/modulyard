# 27 Restaurant

Tables, guests, kitchen, parties and catering. The till, its kitchen screens and ordering by QR code are in [Point of sale](11-point-of-sale.md); this module adds everything around them.

**Used by:** hosts, waiters, chefs, kitchen staff, managers. **Needs:** 01, 02, 11.

## What it does

- [x] Table reservations by phone, online or by message, with the best free table chosen by itself
- [x] Two parties can never get the same table: the database itself refuses it
- [x] Services with days, seasons, last seating, length by size of party, and the most people who may start at the same time
- [x] Tables pushed together, tables kept for walk-ins, closed days
- [x] A picture of the day by table and hour, with late parties, open till bills and allergies
- [x] Walk-ins, and a waiting list that works out how long they wait
- [x] Reminder the day before with a link to confirm or cancel, and a question afterwards how it was
- [x] Deposits for large parties: paid online or at the desk, taken off the bill, or kept when nobody comes
- [x] Guest profiles: likes, diet, allergies, favourite table, visits and missed visits
- [x] Dishes with the 14 allergens, traces, diet, halal and nutrition, and an online menu where guests tick what they cannot eat
- [x] Set menus, parties in the restaurant and catering elsewhere: quote, answer by link, deposit, staff, plan of the day, portions for the kitchen, invoice
- [x] Kitchen list for each day: a usual amount by weekday plus some for each reserved guest, less what is left
- [x] Food safety checks with limits, and what was done when something was not fine
- [x] Waste with its reason and cost
- [x] Tips shared by hours and points
- [x] Reports: guests by day, where reservations come from, which dishes earn their place, waste, food safety book, food for parties, opinions

## Must always be true

- One table has one party at a time, also when two people book in the same second.
- A dish whose allergens nobody wrote down is never shown as safe.
- A food safety check is never changed or removed. A wrong one gets another one after it.
- A quote keeps its prices when a menu changes, and stops counting when somebody changes what the customer read.

## Start in ten minutes

1. **Point of sale, Tables**: add your tables with their seats and area.
2. **Restaurant, Services and opening times**: add Lunch and Dinner. "Most people who can start at the same time" protects the kitchen.
3. **Tables together**: tables you push together for large parties.
4. **Restaurant settings**: turn on online booking and copy the address to your website, or use it as a QR code.
5. **Dishes and allergens**: choose the items of the till, and tick their allergens.
6. Open **Tables today**. Everything of the evening happens there.

## How it works

- **Which table.** The one with the fewest empty seats that is free for the whole time. One table goes before several together. Tables kept for walk-ins are only given to walk-ins.
- **How long.** From the service, by the size of the party. When they leave earlier, press **They left** and the table is free at once.
- **Going around the rules.** Someone with the right "Seat more guests than the opening times and the kitchen allow" can tick **Go around the opening times**. Two parties at one table stay impossible.
- **Deposits.** Set from how many people, and how much each. The guest pays with the link in the email if you connected a payment service, or you record it. Pay it back or take it off by hand at the till; when they do not come, press **Keep the deposit** and it becomes an invoice.
- **Text messages.** Tick **Text messages too** in the settings. Guests with a phone number then get a text when their table is ready and a reminder the day before. This needs a connected [text service](21-connections.md).
- **Orders to collect.** With the online store, a way to collect can have times and a number of orders the kitchen can do at once; see [Website and online store](19-website-store.md).
- **Kitchen list.** "Things to prepare" has a usual amount for each weekday. Type what is still there and the list shows what to make. What gets too old appears under **Use first**.
- **Which dishes earn their place.** A dish is popular when it sells at least 70% of an equal share. It earns well when one portion leaves more than the average. The cost comes from the recipe in the till, or from the item.

Limits: a service that runs past midnight needs a second service that starts at 00:00. Text messages need your own account at a provider, or a connection of your own; see [Connections](21-connections.md).

## Main records

Table reservation, Waiting party, Guest profile, Party or catering, Set menu, Dish, Waste, Food safety check, Tips to share, Service, Closed day, Table rule, Tables together, Thing to prepare, Thing to check.
