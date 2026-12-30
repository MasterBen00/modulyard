# 10 Bookings

Sell time: people, rooms, equipment or seats.

**Used by:** front desk, staff, customers. **Needs:** 01, 02.

## V1

- [x] Services with length, price, preparation and cleaning time
- [x] Bookable staff, rooms and equipment, alone or together
- [x] Working hours, breaks, holidays and special dates
- [x] Online booking page and front desk calendar
- [x] One-to-one, group and class bookings with capacity
- [x] Hold a slot during checkout
- [x] Notice time, booking window and cancellation rules
- [x] Reschedule and cancel through a private link
- [x] Confirmations and reminders
- [x] Deposits and payments recorded
- [x] Walk-ins, check-in, no-show and finished
- [x] Repeating bookings
- [x] Waiting list
- [x] Reports: use, income, no-shows and busy hours

## Full

- [x] Packages, passes and prepaid sessions
- [x] Several services in one visit, in the order with the least waiting, at the desk and online
- [x] Price by time of day, day of the week or season
- [x] Price by staff level or room: a senior can cost more than a junior
- [x] Price by demand: dearer or cheaper when a day fills up, or for early and late bookings. Everybody sees the same price before they book, and it stays while they fill in their details
- [x] Several branches, each with its own time zone, days off, people and services; the front desk and the page of customers can show one branch
- [x] Private staff calendar subscriptions for assigned appointments and classes
- [x] Google and Microsoft calendar: busy times come in, appointments go out (checked against a stand-in, not yet with live accounts)
- [x] Video meeting links: a room of its own for each booking on the company's meeting server, such as Jitsi Meet
- [x] Forms and agreements before a visit
- [x] Queue screen and self check-in
- [x] Staff swaps and replacement: who is free for each booking of somebody who is away, handed over in one go
- [x] Booking widget for any website
- [x] No-show charges, with clear customer consent
- [x] Suggestions to fill empty slots: free times next to the waiting list and regular customers who are due

### Forms, and the widget

- **Before a visit**: a service can have questions (text, yes or no, or choices) and a text the customer agrees to. The confirmation and the reminder ask for it, and the customer answers behind their private link. The answers keep the questions and the text as they were on that day.
- Answers can be private, for example about health. They stand only on the booking, for people who may see it: never in an email, a notification or the history. Erasing a person deletes them.
- **Widget**: Booking settings show one line for any website. It puts the booking page there and gives it the height it needs. No other page of the app can be shown inside another website.

## Must always be true

- One person or room is never booked twice, even with simultaneous clicks.
- A class never passes its capacity.
- Clock changes and time zones never move an agreed local time.
- An expired hold frees its slot.
- A pass cannot be used more times than it was bought for.

## Explain it

"Why is 3 pm not available?" shows the clash, break, preparation time or rule.

## Main records

Service, Resource, Schedule, Availability rule, Hold, Booking, Session, Pass, Waiting list entry, Cancellation rule.

## Passes

- A **kind of pass** has a price, the services it pays for, how many days it runs, and how many visits. Leave the visits empty for as often as they like, such as a month at a gym.
- Sell a **pass** to a customer and start its invoice from there. Later changes to the kind do not touch passes that were sold.
- On a booking, "Use a pass" shows when the customer has a fitting one. The booking then costs nothing more. The pass that ends first is used first.
- A class, or a service with a price for each person, uses one visit for each person.
- Cancelled in time gives the visit back. Cancelled late, or not coming, does not.
- "Take the pass off" brings the old price and deposit back.
- Customers use their pass themselves: after booking online they open the private link in their email and choose **Use my pass**. The public page does not ask for it, because anybody could type somebody else's email address there.
- **Income over time:** on the kind of pass, choose whether the price counts as income on the day of the invoice, day by day while the pass runs, or with each visit. In the last two cases the price without tax waits under "Income received ahead" and its part counts at the end of each month. What is left counts when the pass ends or is cancelled. A credit note for the pass frees as much of what still waits, so nothing counts that was given back.

## Prices by time

A rule makes a time dearer or cheaper by a percentage. One rule counts for each booking: one for the service itself goes before a general one, and the newest goes first. The time at which the booking starts decides. A booking that moves to a time with another rule gets the new price, unless somebody typed the price.

## The waiting room

Customers can check in themselves from the link in their email, from 30 minutes before the start. The app does not check where they are. The page `/bookings/waiting-room` is for a screen on the wall: it shows who was called in and where to go, then who waits. Everybody in the room reads it, so it shows a first name and one letter only. The screen needs a login. Give it a person with a role that can only see bookings.

## A fee for people who do not come

A cancellation rule can name a fee. Customers who book online see the exact amount and tick a box to agree. A single-service quote keeps that amount while the time is held. For a visit with several services, ask the customer to select and agree to the quote again if the total fee changes.

After marking a customer as a no-show, staff can make an invoice or waive the fee. The booking keeps the amount and time of the customer's agreement and the time of any waiver. A retained deposit counts towards the amount owed and posted payments apply to the invoice. Bookings made by staff or from the waiting list only follow the applicable deposit policy.

## Deposits and branch moves

The booking's Money panel shows the deposit still due separately from the full amount left to pay. If a payment request is retried from the same dialog, it reuses the existing receipt. Moving an appointment keeps its payments attached to it.

Find a stand-in shows each affected appointment's branch. Give a person's branch resources the same sign-in so their bookings, classes and holds count against the same availability. If the appointment needs to change location, open it, choose **Move**, and select the service at the new branch. The new branch's hours, availability and prices apply.

## Subscribe to my bookings

Staff can create a private calendar address on the Front desk calendar and add it as a subscription in their calendar app. It contains the times of their own appointments and classes. It omits customer names, notes and contact details. Replacing or revoking the address stops access through the prior address. This feed only shows appointments outside; it does not read anything.

**Google and Microsoft calendars.** Connect "Google Calendar" or "Microsoft 365 calendar" once under Settings, Connections. After that each person opens My account and presses "Connect my calendar". While their calendar is busy, or they have approved leave, nobody can book them online, and staff see why. Staff can still book with "Outside the hours". Their appointments, classes, calls and meetings are written into that calendar, move with it and disappear when cancelled. A company uses one of the two services. The app looks every ten minutes at the next 90 days and keeps only times, never what an event is about.

## Paying and reminders

With a [payment service](02-accounting.md#getting-paid-online) connected, the private page of a booking has a button for the deposit, or for the whole price. After the deposit it offers the rest. Money given back goes to the same card.

Under Booking settings, reminders, new times and cancellations can also go out as [text messages](21-connections.md#text-messages), also to customers without an email address.
