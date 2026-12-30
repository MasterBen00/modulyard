# 11 Point of sale

A fast till that keeps selling when the internet stops.

**Used by:** cashiers, shop managers. **Needs:** 01, 02, 03.

## V1

- [x] Touch, keyboard and barcode selling
- [x] Search, favourites, variants, weight items and notes
- [x] Discounts and price change with permission
- [x] Hold, recall and split bills
- [x] Cash, card, wallet, store credit and mixed payment
- [x] Payment terminals recorded by hand at first
- [x] Receipt printing, email and cash drawer
- [x] Returns and exchanges, linked to the original receipt
- [x] Open and close shifts, cash in, cash out and counted difference
- [x] Cashier PIN and manager approval
- [x] Offline selling with automatic sync
- [x] Customer lookup and credit sale with limits
- [x] Reports: shift, daily, item, cashier, payment and margin

## Full

- [x] Restaurant: tables by room, orders that stay open, courses, kitchen stations and screen, tips, split by guest
- [x] Restaurant: recipes that take ingredients from stock, and what each dish costs
- [x] Restaurant: drawn floor plan
- [x] QR menu and self ordering at the table
- [x] Customer-facing display
- [x] Self checkout: customers scan and pay by card, wallet or gift card
- [x] Loyalty points, gift cards and coupons
- [x] Card reader beside the till, through Stripe Terminal
- [ ] Mobile wallets that tell the till themselves
- [ ] Fiscal device support through country packs
- [x] Order online and collect in store: the till finds the order, takes the money into the shift and hands the goods out
- [x] Stock lookup and transfer between shops
- [x] Serial, batch and expiry at the till
- [x] Layaway and deposits
- [x] Head office control for prices, screens and rules
- [x] Unusual activity report: many voids, refunds or drawer openings
- [x] Shop staff goals

### Customer screen and goals

- **Customer screen**: in the menu of the till, choose "Open the customer screen" and drag the new window to a second screen. It shows the lines, the total and the change, never a name or a note, and works without a connection.
- **Goals of cashiers**: an amount before tax for some days. The cashier sees it in the menu of the till, and the report shows everybody's.

### A card reader beside the till

The till can send the amount to a reader of Stripe Terminal and hears when the customer paid, so nobody types an amount twice. It works with readers that go on the internet themselves, such as the Stripe Reader S700 or the BBPOS WisePOS E, in the countries where Stripe offers them. Readers that need a phone beside them do not work here.

1. Add the reader in your account at Stripe, then connect **Stripe Terminal** under **Settings**, **Connections** with your secret key.
2. Open **Till settings** and choose the reader of each till under **Card readers**.
3. Open **Ways to pay**, choose the card, and switch on **Send the amount to the card reader of the till**.
4. At the till choose **Pay**, the card, then **Send to the card reader**. The receipt comes when the card was accepted.

- **A card was refused:** the till says why. **Try again** uses the same payment, so nobody pays twice. **Cancel** clears the reader.
- **The reader is off, or broken:** choose **Use another machine**, take the card there and finish by hand. A till without a connection does the same.
- **The till closed after the customer paid:** open the bill and choose **Pay** again. The payment is there already.
- **A return** goes back to the card that was used, after the manager approved it. In Canada, debit cards of Interac must be there again, so Stripe refuses: give the money back in another way.
- **Card payments without a receipt**, and refunds that did not arrive, are on the list of things to look at. Every payment is under **Card reader payments**.
- Deposits for kept goods and orders that are collected are still typed in by hand.

**Tested** with a stand-in that answers as Stripe's guide says, not with a real reader. Stripe has simulated readers for test keys: try one first.

### Self checkout

A cashier opens the till as usual, then chooses "Self checkout" in the menu. Customers scan or look for their things and pay without cash. A reload does not lead out of it: that takes "Staff" and a PIN.

- With a [card reader](#a-card-reader-beside-the-till) the till hears by itself that somebody paid. With any other card machine, a member of staff confirms each payment with a PIN. A gift card that pays everything needs nobody.
- When you start it, choose the categories that staff look at first, such as things only for adults. Things with a serial number or a batch, things to weigh, and gift cards to sell are added at the till: open it with "Staff", and what was scanned is still there.
- After 90 seconds without a touch it asks whether somebody is there, and then takes the things off.
- Without a connection nobody can pay here, and the till opens again only when the connection is back.
- The sales belong to the cashier who opened the shift. Use the browser's kiosk mode, so customers cannot leave the page.

### Rules of shops

Head office can give some tills other prices, buttons and limits. All other tills follow the till settings.

1. For other prices, make a price list and tick **Only where it is chosen**. It goes before the lists for everyone. A price for the customer goes before both.
2. Open **Till settings**, then **Rules of shops**, and add one. Choose the price list, the most discount, the buttons, the ways to pay and the text under the receipt. What you leave empty stays as it is everywhere.
3. Open each till of the shop and choose the rules. Many tills can use the same.

A till gets changes within 15 minutes, or at once when somebody opens it. **Last got its prices** in the list of tills shows which one has not been online. A till without a connection goes on with the prices it has, so its receipts can carry a mark that the price was another one.

### Publishing an assortment

Open **Till assortments** and choose the shop rules and catalogue items for a draft. A manager marks it reviewed, then publishes it to every till using those rules. The till shows the name of the saved assortment with its items. **Get items again** fetches the latest release. An offline sale made from an older assortment is kept with a note for review when it reconnects.

### Cross-store returns and shift settlement

- In **Return or exchange**, enter the original receipt number. Check the selling and receiving stores, then choose what comes back. A manager enters a PIN before the receiving till can give the refund. The return uses the original price and tax and puts sellable goods into the receiving store's stock.
- **Shift settlement** lists closed shifts with counted differences. The shop manager records what happened. A different person with review permission can confirm the explanation. A late receipt can reopen the exception. The original count and accounting entries remain available.
- **Not sent yet** on the till distinguishes pending and rejected entries. After resolving a rejection, retry its receipt from the list. **Till stock exceptions** in the office shows saved receipts whose stock movements still need attention.

### Goods kept for a customer, and stock in other shops

- **Keep for a customer**: put the goods on the bill, choose the customer, and choose "Keep for a customer" in the menu of the till. They pay a part or nothing. The price stays, and the goods are reserved in stock.
- **Kept for customers** lists what waits. There the customer pays another part, keeps it longer, collects it, or cancels. A cancelled deposit goes back, or stays as store credit.
- A deposit is no sale. In the books it is a credit of the customer, and the receipt uses it when they collect. It cannot pay for something else before that. Some countries want the tax on a deposit at once: ask your accountant, as the till counts tax when the goods are collected.
- Your list of what needs attention shows kept goods nobody collected in time.
- **Stock in other shops** shows what each warehouse has free. "Ask for it" makes a stock transfer that somebody there sends.

## Must always be true

- An offline sale syncs once, never twice and never lost.
- Expected cash equals opening cash plus recorded cash movements.
- Returned quantity never exceeds sold quantity.
- Each receipt number is unique across tills, including offline.
- A finished sale cannot be edited.

## Offline limits

Card approval, shared gift card balances and exact stock in other shops need a connection. The till says so clearly, and uses set limits for risky offline actions.

## Explain it

A cash difference opens to each sale, refund and drawer action in the shift.

## Main records

Till, Shift, Sale, Sale line, Tender, Refund, Cash movement, Offline queue item, Table, Kitchen ticket.

## How V1 works

**Start.** Set up Accounting, then open Till settings and press "Make the usual set-up": one till, a manager, the usual ways to pay and the usual cash reasons. Give every cashier a PIN. A role needs the right to sell; it needs no right to the books or the stock.

**Selling.** Open the till, count the drawer and scan. The box always gets what the scanner types. `3*tea` adds three. Click a line to change the quantity, unit, price, discount or note. F2 opens the customers, F4 holds the bill, F9 pays. Items sold by weight ask for the weight, or come with the weight from a scale label.

**Without a connection.** Open the till once with a connection. After that the page, items and prices are kept on the device. Every sale is written to the device first and sent afterwards with its own key, so it arrives exactly once, also when the browser closes halfway. The top bar shows what was not sent. Without a connection you cannot use customers, on account, store credit, returns, approvals by a manager, another cashier, or opening and closing a shift. A browser allows this only over https or on localhost. Do not clear the browser's data while something waits.

**Managers.** A discount above the limit, and returns when you want so, ask for a manager's PIN. The approval counts for that bill as it is; when the bill changes, it is asked again.

**Closing.** The cashier counts first and sees the expected cash afterwards. A difference is posted to its own account. A manager can close a shift from the office when a till is broken; sales it still holds are added later and marked.

**Stock.** The sale is final when it is saved. When the goods cannot be taken from stock, such as an item with a serial number, the receipt says so, and somebody finishes it under Receipts.

**Printing.** The Print button uses the browser, on 80 mm paper. Chrome and Edge can also talk to an ESC/POS printer directly by USB serial, which opens the cash drawer too. This direct way is written after the ESC/POS commands but was **not tried on a real printer**.

## Restaurant

Add tables under Till settings, and the till shows the room. An open order is kept by the server, so every device sees it. When two people change the same order, the second one is told and gets the newest version.

- **Kitchen.** "Send to the kitchen" sends only what is new, all of it or one course. Stations make the categories you give them, and a category below one of those too. An item that no station makes, such as a bottle, goes nowhere. Without stations, everything goes to one kitchen. What is taken off later arrives as "Stop". The screen is at `/kitchen` and asks for news every 4 seconds; its permission is "Use the kitchen screen".
- **Paying.** Guests can pay apart, by guest number or by piece. A payment takes its lines off the order, so nothing is paid twice. A sale from a till without a connection always counts; when it does not fit the order any more, it is marked for somebody to check.
- **Leaving without paying** needs a manager once the kitchen has the order.
- **Tips** are off at first. They are no income: they go to the account "Tips for the staff" until you pay them out with the cash reason of the same name. The reports are "Tips" and "Kitchen".

Tables need a connection. Selling without a table does not.

## The menu on guests' phones

Fill "Guest menu" with parts and dishes, switch it on under Till settings, and print one code for each table. Guests see dishes, prices and what they contain. When ordering is on, they choose dishes, call the staff or ask for the bill. Nothing goes to the kitchen by itself: the request shows at the till, and somebody puts it on the bill of the table or refuses it. The guest sees the answer. Nobody pays on the phone. A table can have five open requests, requests stop after three hours and are deleted after a week. No name or phone number is asked for. A stolen code can be made invalid on the table.
