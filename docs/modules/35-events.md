# 35 Events and tickets

Halls with a plan of the seats, events, a page where guests buy tickets, codes, a waiting list, a box office, a door that scans, badges, and the result of each event. For theatres, concerts, conferences, courses, tastings and clubs.

**Used by:** people who plan events, the box office, people at the door, accountants and guests. **Needs:** 01, 02. Works with the [website](19-website-store.md) and [connections](21-connections.md) for card payments.

For a free open day with a list of guests, the small events in Marketing are enough. Use this module when places have a price, a seat or a limit for each kind.

## What it does

- [x] Halls with areas: rows with seats, or places where people sit or stand anywhere. Seats that do not exist, and places for wheelchairs
- [x] Events with a time, a place, a picture, a programme, good things to know, and an address to join online
- [x] Kinds of tickets with a price, a limit, a time in which they are sold, and an area of the hall
- [x] A page with all events, and a page for each one, without an account for the guest
- [x] Guests choose their seats on the plan, or get the best free ones side by side
- [x] Discount codes for one event or all, with a limit and a last day, and codes that open a hidden kind of ticket
- [x] Questions to buyers, once or for each ticket
- [x] Pay now by card, or reserve and pay within some days. Places that nobody pays for are free again by themselves
- [x] A waiting list. Whoever is first gets the free places for some hours, and a mail
- [x] Each guest has a page with the tickets, to pay, to give a ticket to somebody, to cancel and to give stars afterwards
- [x] Tickets by mail with a file for the calendar, on the phone with a QR code, and on paper
- [x] A box office for the phone and the counter, also for people without a name
- [x] A door that reads codes with the camera or a scanner, or finds a guest by name. It goes on without a connection
- [x] Tickets that work once, or once each day
- [x] Badges of 90 by 55 mm
- [x] Letters to all guests, a reminder the day before, and a thank you the day after
- [x] Everybody hears it when the time or the place changes, or when the event is called off. Card payments go back by themselves
- [x] The same event again on other days
- [x] Who works when, the budget, and what the event brought
- [x] Reports: results, kinds of tickets, sales by day, codes, guests and their answers

## Must always be true

- One seat has one ticket, and an area never has more guests than places, also when many people buy at the same moment.
- A ticket has a code that works only once it is paid, or once you said that it may be paid later.
- A ticket that was given to somebody has a new code, and the old one opens nothing.
- Places are not given to others while somebody is on the payment page.
- A ticket lets one person in once, or once each day.
- A seat or kind of ticket that somebody bought cannot be taken out of the hall or the event.
- What a guest paid is on the bill of the booking, and comes into the books once.
- The page of a ticket shows nothing about other guests.

## Start in ten minutes

1. **Halls**: write down the areas. For rows with seats, enter how many rows and how many seats. The plan is shown beside the form. Skip this when you have no hall of your own.
2. **Events**: a name, when it is, and the kinds of tickets with their price. Choose the area of the hall for each kind.
3. Press **Put it on sale**. The address of its page is shown beside the event.
4. To take cards, connect a payment service under **Connections**. Without one, tick **People can reserve and pay later** and write how to pay in **Event settings**.
5. Buy a ticket on the page of the event, as a guest does.
6. On the day, open **What is on** and press **Door** on a phone.

## How it works

- **Being bought.** Places are kept for 15 minutes while somebody pays. You can change this in **Event settings**.
- **How many fit in** is the smallest of three numbers: the limit of the kind, the places in its area, and **People at most** of the event.
- **The best seats** are side by side in the row nearest to the stage. When no row has enough, single seats near the front are given. Places for wheelchairs are never given like this, only when somebody chooses them.
- **The door without a connection** decides from the list it loaded. It does not know tickets that were sold since then, or guests whom another door let in. When the connection is back, it sends what it scanned and shows what did not fit. Open the page before the doors open, and leave it open.
- **Names on the device** at the door are gone when the tab is closed. Only codes and times that were not sent yet stay.
- **Giving money back.** A card payment goes back to the card. Cash and transfers you give back yourself, and the booking shows how much.
- **Cancelling in time** gives the guest the full price back. When you cancel for them, you can keep a part.
- **The books.** Payments are written down as they come. Press **Put the sales in the books** after the event, and each booking gets its invoice.
- **Times** are shown on the clock of your company, wherever the guest is.

Limits: a plan has straight rows, not a round hall drawn seat by seat. Prices are for a kind of ticket, not for a single seat. There are no tickets for the wallet of a phone, and nobody can sell a ticket on to a stranger here. A developer can add these, see [connections](21-connections.md).

## Main records

Hall, Event, Discount code, Booking, Ticket, On the waiting list.
