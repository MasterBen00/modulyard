# 03 Inventory

Know what you have, where it is, what it cost and what is promised.

**Used by:** store staff, buyers, managers. **Needs:** 01.

## V1

**Places and movement**
- [x] Warehouses, zones, shelves and bins
- [x] Receive, deliver, transfer, return, adjust and scrap
- [x] Transfers in two steps, with stock in transit
- [x] On hand, reserved, available, incoming and outgoing amounts
- [x] Reservations, with release and priority
- [x] Part deliveries and back orders

**Tracking**
- [x] Batches with expiry, and serial numbers
- [x] First in first out, first expired first out, or chosen by hand
- [x] Full trace: supplier to customer, and back
- [x] Stock owned by others, such as consignment

**Control**
- [x] Reorder levels and suggested purchases
- [x] Full and cycle counts, blind count, recount and approval
- [x] Reasons for loss and damage
- [x] Average and first-in-first-out cost
- [x] Stock value on any past date

**Warehouse screens**
- [x] Phone-friendly receive, pick, pack and count with barcode scanning
- [x] Pick lists, packing slips and labels

**Reports**
- [x] Stock card, value, ageing, slow items, expiry and shortages

## Full

- [x] Put-away rules and suggested bins
- [x] Picking rounds: several deliveries in one walk with a basket for each, a suggested set that lies close together, and one zone per person
- [x] Packages inside packages, pallets, weight and volume. An item without a weight leaves the weight of its package open
- [x] Extra costs such as freight and duty shared across items
- [x] Quality hold and release
- [x] Forecast from sales history, season and supplier lead time
- [x] ABC grouping and count schedules
- [x] Recall: find every affected customer and stop further delivery
- [x] Direct supplier-to-customer delivery, counted in and out in one step, and cross-docking: a receipt shows which goods go straight on to a customer
- [x] Shipping labels. Drivers, couriers and proof of delivery are in module 20
- [x] Offline counting with safe sync, in the phone app
- [x] Offline receiving and picking: the page Warehouse on a phone keeps the work and sends it when there is a connection
- [x] Loading doors: when which vehicle comes, who waits, a loading list with the last stop first, and a report on waiting
- [x] Standard costs with a start day, and reports on what cost more or less than it should. The books keep the real cost

## Must always be true

- Stock equals the sum of its movements.
- Two people cannot reserve the same item.
- Available stock never goes below zero unless a company allows it, and then it is flagged.
- A serial number is in one place at a time.
- With Accounting present, stock value equals its ledger account.

## Explain it

Click "available: 12" to see stock on hand, each reservation and each expected delivery. Click a cost to see the purchases behind it.

## Main records

Warehouse, Location, Movement, Transfer, Reservation, Batch, Serial, Package, Count, Cost layer, Reorder rule.

## Hold and call back a batch

Open a batch or serial number and change its state.

- **Held** and **Called back** need a reason. The goods stay in stock, but nobody can send, sell or use them, and they no longer count as available. Moving them and writing them off still works.
- What was promised from that batch is taken back at once, and those deliveries get other goods if there are any.
- "Where it went" shows what is still here, every batch made with it (up to ten steps of production), and each customer who still has some, less what came back.
- "Hold what was made with it" holds those batches too, with the same reason.
- For a batch that is called back, people with the right can email those customers. Nobody gets it twice, and customers without an address are counted so you can call them.
- Set it to **Fine** and it goes to the deliveries that wait.

## Extra costs of goods

1. Book the bill of the shipper or customs on the account "Freight and duty to share" (1360). It appears with the first extra cost you add.
2. Add an **extra cost**: which goods receipts it was for, the costs, and whether to share by what the goods cost or by quantity. You see what each item gets before you post.
3. Posting raises the cost of what is still here. For goods that already left, their part goes to the cost of sales. The account 1360 goes back to nothing.

A posted one stays. To correct it, add another with a minus amount. Goods that belong to others get nothing. VAT you can claim back is not a cost of the goods, so leave it out.
