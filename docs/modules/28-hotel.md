# 28 Hotel

Rooms, reservations, front desk, cleaning and prices for hotels, guest houses, hostels and holiday flats. For renting out a flat by the month, use [Property](23-property.md) instead.

**Used by:** front desk, cleaners, managers, accountants. **Needs:** 01, 02.

## What it does

- [x] Room board: every room and day in one picture, with free rooms by type, repairs, and reservations that have no room yet
- [x] A room is never sold twice for the same night: the database itself refuses it
- [x] Front desk: who arrives, who leaves, who is here, what is still to pay, late guests, what guests asked for
- [x] Check-in with room and registration cards, check-out with the bill, moving to another room, leaving early
- [x] Price plans with meals, weekend prices, more people, longer stays, early and late booking, secret codes, deposits and costs of cancelling
- [x] Plans that follow another plan, such as "10% less, never free to cancel"
- [x] Seasons and rules: other prices, fewest nights, days when nobody arrives or leaves, days that are not sold
- [x] Price calendar: every price of every day beside how full you are
- [x] Extras such as parking and breakfast in the room, for a stay, a night or a person
- [x] Tax of the town for each adult and night, on every bill
- [x] One bill for each stay, with taxi, minibar and restaurant, paid at any time and turned into an invoice
- [x] Closing the day puts each night on the bills, finds who did not come, and can run by itself
- [x] Groups: rooms that are kept until a day, agreed prices, reservations made in one step, and one payer for the rooms or everything
- [x] Offers that keep rooms until a day, answered by the guest with a link
- [x] Booking page for your site: rooms with photos, prices, several rooms at once, extras and terms
- [x] A page for each guest: check in from home, pay, ask for a taxi or towels, do not disturb, cancel
- [x] Cleaning on a phone: which room first, who does it, shared out fairly, checked by a second person if you want
- [x] Calendars of other booking sites in both directions
- [x] Lost and found, repairs, rooms out of order
- [x] Reports: rooms sold with average price and income for each room, where bookings come from, plans, what is booked ahead, tax of the town, nationalities, commission, cleaning, who is in the house

## Must always be true

- One room has one guest a night, also when two people book in the same second.
- A type is not sold more often than it has rooms, unless somebody with the right goes around the rule.
- A price that was agreed does not change when a plan or a season changes.
- A night goes on the bill once, however often a day is closed.
- Registration cards are removed after the days you set. The guest's own page never shows document numbers again.

## Start in ten minutes

1. **Room types**: name, beds, photos, and how many people the price is for.
2. **Hotel rooms**: number and floor. Connect rooms that have a door between them.
3. **Price plans**: one plan with a price for each room type. Say until when cancelling is free.
4. **Hotel settings**: when rooms are ready, weekend nights, tax of the town.
5. Turn on **Guests can book a room online** and put the address on your website.
6. Press **Reservation** at the **Front desk**. It shows what is free and what it costs.

## How it works

- **A price** is: the room by plan, weekend or season, plus more adults and children, plus meals, less the part for a long stay. When two seasons change the price of a day, the shorter one counts, so a trade fair goes before the whole summer. Of two that are as long, the one that names the room type or plan counts. The nights on the reservation show each price.
- **Rooms come later.** A reservation is for a room type. Press **Give rooms** to let Modulyard place everybody, or choose a room yourself. It fills gaps, so long stays keep fitting.
- **Closing the day.** Early in the morning last night goes on each bill, with meals, extras and tax. Reservations of guests who did not come stay open until you press **Did not come**. Whether they pay is your choice.
- **Leaving early.** You choose whether they pay the nights they were here or all nights they booked.
- **Somebody else pays.** In a group, "Whoever booked pays" moves the rooms or everything to the bill of the group. Guests then only see what is theirs.
- **Restaurant and shop.** Sell at the [till](11-point-of-sale.md) as usual, or add a line to the bill of the stay so they pay when they leave.
- **Text messages.** Tick **Text messages too** in the settings, and guests with a phone number get the reminder before they arrive as a text too. This needs a connected [text service](21-connections.md).
- **Other booking sites.** Add a calendar for a room, paste the address the other site gives you, and give them the one Modulyard shows. It is read every hour.

Limits: calendars tell other sites only which days are taken, not prices, and with up to an hour of delay. Instant exchange with large booking sites needs a contract with them and your own connection; see [Extending Modulyard](../guide/3-extend.md). Electronic door locks and sending cards to the police also need your own connection, because every country and maker does it differently.

## Main records

Hotel reservation, Hotel group, Registration card, Guest request, Found thing, Room out of order, Room type, Hotel room, Price plan, Season or rule, Hotel extra, Calendar of another site.
