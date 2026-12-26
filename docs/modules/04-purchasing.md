# 04 Purchasing

From "we need this" to a checked and approved supplier bill.

**Used by:** buyers, managers, store and accounts staff. **Needs:** 01.

## V1

- [x] Purchase requests with reason, needed date and budget label
- [x] Approval by amount, category and department
- [x] Ask several suppliers for quotes and compare them side by side
- [x] Purchase orders with terms, taxes, delivery dates and attachments
- [x] Email or print orders, and record supplier confirmation
- [x] Order changes with version history and fresh approval
- [x] Part receipts, over- and under-delivery limits
- [x] Service receipts, confirmed by the person who asked
- [x] Three-way match: ordered, received and billed
- [x] Hold a bill when price or quantity differs
- [x] Supplier returns and expected credit
- [x] Supplier prices with dates and quantity levels
- [x] Reports: spend, open orders, late deliveries, price changes

## Full

- [x] Long-term agreements and scheduled releases
- [x] Tenders with sealed bids, scoring and award record
- [x] Supplier portal: enter prices, confirm orders, say what is on its way, send the bill number and see what was paid
- [x] Papers of suppliers with approval and expiry: the supplier is asked by mail 30 days before the end, and a needed paper that is missing stops new orders
- [x] Supplier sign-up by the supplier: a public page, somebody decides, and the papers to show are asked for
- [x] Supplier score for price, quality and time
- [x] Automatic orders from reorder levels, grouped by supplier
- [x] Budget check that sets aside money when an order is approved
- [x] Import purchases: letter of credit, shipment, customs and landed cost
- [x] Buying for a project, asset or customer order
- [x] Subcontracting with materials sent to the supplier (with the manufacturing module, see its guide)
- [x] Spend analysis and saving suggestions
- [x] Unusual pattern alerts: split orders, a new supplier added by the buyer, sudden price rise. A changed bank account needs a second person, see contacts

## Must always be true

- Nobody approves their own request unless the company allows it.
- An approved order cannot gain value without new approval.
- Total billed cannot pass total received beyond the allowed limit without approval.
- Sealed bids stay hidden until opening time.

## Explain it

A held bill states the reason: "Billed 100, received 90, difference 10 at ৳250."

## Main records

Purchase request, Quote request, Supplier quote, Purchase order, Order version, Receipt, Match result, Agreement, Supplier score.

## Tenders

A bid is encrypted when it is saved, and nobody can read it before the closing time. The lowest price gets 100 points and the others in proportion. The rest of the points are given by hand. An award to a bid with fewer points needs a reason. The award does not make an order by itself.

## Buying from abroad

An **import shipment** keeps everything about goods on their way in one place. It holds one or more placed purchase orders.

1. Write down the carrier, the ports and the day the goods are expected. The orders and the goods receipts that wait for them take over that day.
2. With a letter of credit, enter its number, the last day to ship and the day it ends. The papers must reach the bank within the days the letter names. When it names none, 21 days after shipping count (ICC rules UCP 600, article 14 c).
3. Tick off the papers as they come. The usual ones are on the list from the start.
4. Press the next step as the goods are shipped, arrive and pass customs. Customs needs the number of the declaration.
5. Enter each cost, first as expected and later as real. The page shows how much they add to the price of the goods.
6. Receive the goods in the stock, then press "Add the costs to the goods". This starts an extra cost document. Post it, and the cost of each item goes up by its part.

Book the bills of the carrier, the agent and customs on the account "Freight and duty to share". Tax that you get back is no cost of the goods, so leave it out here.

Dates that come near or have passed stand on the shipment and among the things to look at on the first page. The report "Goods on the way from abroad" lists all open shipments. Amounts are in the currency of the company. The letter of credit only names its own currency.
