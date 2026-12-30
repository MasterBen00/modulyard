# 40 Laundry

A counter for tagged laundry, dry cleaning and alterations, with machine loads, collection rounds, claims, and linen service for hotels and restaurants.

**Used by** the counter, laundry workers, drivers, laundry managers, and accountants. **Needs** [Contacts and catalogue](01-contacts-catalogue.md) and [Accounting](02-accounting.md).

## What it does

- [x] Orders for a customer or a walk-in, priced per piece or per kg
- [x] Wash, dry clean, iron and repair prices, with price changes by date and lower prices by quantity
- [x] Express charges and promised days that allow for closed days and daily capacity
- [x] Prepaid packages with a piece balance and an expiry date
- [x] A numbered QR tag for each piece or weighed bag, and a paper ticket for the customer
- [x] Colour, brand, stains, damage photos, declared value, care limits and wishes
- [x] Your own work steps, with a history of scans, missing pieces, rewash and returns
- [x] Machine loads with programs, chemicals, care checks and a measured temperature
- [x] An order taken by mistake can be cancelled until work begins. Its packages and its place in the day come back
- [x] Rails and shelves, with collection of all or some pieces and a check for payment
- [x] A customer link, online payment, ready messages, collection reminders and storage fee text
- [x] Damage and loss claims, with posted credit notes or recorded payouts
- [x] Public collection booking, weekly repeats and driver rounds with bag counts and delivery proof
- [x] Linen contracts for customer stock and rented linen, with dirty in, clean out, shrinkage and monthly bills
- [x] Reports on counter charges, work by day and person, late orders, uncollected pieces, claims and linen at customers

## Must always be true

- The count on a promised day stays within the limit when two counters save at once.
- Every piece has its own tag. An order reaches ready when all pieces still due are ready.
- A tag occupies one rail or shelf position at a time. A position becomes free when the piece leaves or goes back for work.
- Laundry goes out after payment or when the order was approved to go out on account.
- A prepaid piece can be used once, and the customer can use it through the expiry day.
- A load keeps the program it started with. A piece cannot enter a program that exceeds its care limits.
- Bookings share the same window limit, and public order pages show only the customer's basic order information.
- Claims are decided once. A linen contract has one posted bill per finished month.

## Start in ten minutes

1. In **Laundry prices**, add a shirt wash price and a price for a wash bag by the kg. Add a customer under **Contacts** or use a walk-in.
2. In **Laundry settings**, choose open days, the number of tags you can finish each day and the steps your workers use.
3. Open **Take an order**, add pieces, save, and print the ticket and tags. Give the customer the ticket.
4. In **Scan laundry**, scan or type a tag. Take it through the steps. Put a packed piece on a rail or shelf.
5. Set up Accounting to record payment and make an invoice. Hand out the pieces by tag at the counter.
6. Add a collection window and open the booking page in **Laundry settings**. Add a round on the day of the visit and assign the stop.

## How it works

- **Prices.** Use the same piece name, service and unit on price changes. Set **Quantity from** to zero for the usual price. Add a line from a larger quantity to offer a better price. Rates and tax-inclusive amounts used at the counter stay on the order.
- **Care.** Mark the highest temperature, whether the piece can tumble or take bleach, and any chemical names to avoid. Workers choose a program and scan all tags into the load. A finished load keeps the actual temperature and flags pieces that were too hot.
- **Collection.** Pack every piece, or scan only the ready pieces the customer collects today. The order page shows missing tags. The customer page uses a private link and leaves out names, photos, care notes and places.
- **Money.** Post invoices in Accounting and record counter payments from the order's **Laundry bill** so handout can see them. Set up a payment connection to offer online payment. A package is available after its invoice and receipt are posted. Approve an order on account only for an agreed customer.
- **Rounds.** Customers pick a free collection window and leave an address. The counter puts stops on a round. The driver records bags and any missed stops. For a delivery, add a photo or have the recipient sign.
- **Linen.** Add a contract for the linen you count together. Record deliveries in order. The stock at the customer is the opening stock plus clean linen delivered, minus dirty linen collected and losses. Post the prior month's bill from the contract. The charges use the prices that applied at each delivery.
- **Morning warnings.** The dashboard shows late orders, pieces to find, open claims and ready orders still waiting for collection. Email and text messages use the customer's contact details and the company's connections.

Limits: a weighed bag gets one tag and reserves one place in the day's work. Record one service per tag. Care checks use the limits people enter and the temperature they measure. Weighed bags and item counts are entered by people. Routes and linen visits are planned by the counter. Weekly bookings are copied when capacity is available. Storage fee text is a notice. Managed stock in this module is the linen at each customer.

## Main records

Laundry price, Laundry order, Tagged piece, Prepaid package, Machine program, Machine load, Laundry claim, Collection window, Laundry round, Laundry stop, Linen contract, Linen delivery.
