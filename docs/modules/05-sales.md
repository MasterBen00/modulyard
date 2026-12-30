# 05 Sales

From quote to delivered and paid order.

**Used by:** sales, order desk, managers. **Needs:** 01.

## V1

- [x] Quotes with sections, options, images, notes and expiry
- [x] Quote versions and comparison
- [x] Customer views, comments, accepts or declines online
- [x] Sales orders from a quote, reorder, import or API
- [x] Price lists, discounts and discount approval
- [x] Margin display and minimum margin warning
- [x] Credit limit and overdue check, with approved override
- [x] Live stock and promised delivery date
- [x] Part delivery, part billing, deposits and milestone billing
- [x] Order changes and cancellation with correct reversal
- [x] Returns, inspection, exchange, credit or refund
- [x] Sales teams, areas and targets
- [x] Reports: sales, margin, conversion, open orders and returns

## Full

- [x] Product configurator with allowed combinations: questions, choices with their price, and what goes only with or not with what
- [x] Promotions, coupons, bundles and free items, with clear stacking rules
- [x] Long-term customer contracts and call-off orders
- [x] Commission by product, margin, team and payment received
- [x] Customer portal: quotes, orders, invoices and returns, with ordering again and asking to send something back
- [x] Field sales: rounds by weekday, customers in the order of the visits, orders taken offline, and a report of planned and made visits
- [x] Orders from eBay, with stock and parcel numbers kept the same there
- [x] Dealer and distributor levels, with their stock and claims, typed by us or by the dealer in the portal. An accepted claim starts a draft credit note
- [x] Pre-orders and stock sharing when supply is short
- [x] Export papers: commercial invoice with Incoterms 2020 and customs codes, and a packing list with weights and volume. They book nothing in the accounts, and use the currency of the company
- [x] Sales forecast
- [x] Suggested add-ons and replacements

### Selling on eBay

Orders from eBay become sales orders here, stock numbers go there, and the buyer gets the number of the parcel. You need a seller account and an application at developer.ebay.com.

1. Open **Settings**, **Connections**, choose **eBay** and type in the two keys of your application. Copy the address shown there into the application on eBay's side. eBay gives that address a name, the RuName: type it in as well. Then sign in.
2. Open **Marketplace** under Sales. Choose one customer that stands for all eBay buyers, and the day from which orders count. The name and address of each buyer stay on their order.
3. Give each item here the same code as on eBay. When a code is unknown, the order waits, and you choose the item once.
4. Say whether stock is kept the same on both sides. **Compare now** shows both numbers for each item before you do that.

**Good to know**

- An order counts once, however often eBay sends it. When the buyer cancels before you sent it, the order here is cancelled too.
- eBay shows stock only for listings that were made through its inventory tool or by a program. Older listings bring in orders, but their stock number stays as it is.
- Prices are not sent. eBay's fees arrive with the bank payment, so book them there.
- **Tested** with a stand-in that answers as eBay's guide says, not with a live seller account. Without live keys it talks to eBay's own test site, so try it there first.
- Daraz and other marketplaces need a [connector of your own](../guide/3-extend.md#a-connector-for-a-real-service).

## Must always be true

- An accepted quote keeps its exact prices and terms.
- Billed quantity never exceeds what the billing rule allows.
- A cancelled order releases all of its reserved stock.
- A refund never exceeds what was paid.
- Commission is reversed when a sale is refunded.

## Explain it

Each line shows how its price was built: list price, quantity rule, promotion, manual discount and tax.

## Main records

Quote, Quote version, Order, Order line, Delivery request, Return, Promotion, Contract, Commission rule, Target.

## Products to put together

Set up a product with questions, such as Colour or Width. An answer is one of your choices, or a number between two limits. A choice can cost more or less, and can take an item from the stock. Rules say "Oak only with Black legs" or "Glass not with Drawers". Several "only with" choices of one question mean that any of them is fine.

On a draft quote or order, "Put a product together" asks the questions, greys out what does not fit and says why, and shows how the price is built. The result is one line with everything that was chosen, and free lines for the items that go with it. To change it later, remove the lines and put it together again.

## Offers

An offer gives a percent off or free pieces, between two days. It can be for one item, a category, customers with a tag, from a quantity or an order amount, together with another item, or only with a code. A quote or order uses offers when "Use offers" is ticked. Prices that somebody already agreed to stay as they are: an order from an accepted quote, a contract or the online store, and a replacement for something that came back.

- **A discount somebody typed wins.** That line gets no offer on top.
- **One offer for each line:** the one that saves the customer most. Offers on different lines do not touch each other.
- The offer must run on the day of the quote or order. Every save works it out again, and a free line stays the same line.
- An accepted quote keeps what it promised, also after the offer has ended.
- Offers need no discount approval. The least margin still shows next to the order.
- The report "Offers used" shows what each offer sold and gave away.
- A code that takes the same percent off everything, for every customer, works at the till too. Codes made in Point of sale and points work only there.

## Work that becomes a project

With Projects, a confirmed order can start its project: open the order and choose **Start a project**. A template brings the tasks. The order keeps sending the invoices, and they show as income of the project. See [Projects](08-projects.md).

## Commission

- A **commission rule** gives a percent of sales before tax, or of the margin. It is earned when the invoice is sent, or as the customer pays. It can be for one person or team, and for one item or category.
- Each line of an order follows one rule, by the day of the order: first the rule for the person, then the team, then the item, then the category.
- A **commission** is a statement for one person up to a day. It works out everything they ever earned and takes off what earlier statements gave. So a credit note or refund takes commission back by itself, and what was too much comes off the next sales.
- On the first day of a month everybody who earned something gets a draft. Someone else has to approve it, unless you work alone. Approving books the cost and the debt; "Mark as paid" books the money.
- A rule that paid somebody can only be ended. Sellers see only their own commission.
- **Know this:** the margin uses what the goods cost when they left, or the item's own cost. Costs nobody entered count as nothing. A deposit counts once the real invoice is paid. Commission here is not on a payslip: where it is taxed as salary, pay it through payroll instead and do not use "Mark as paid".

## Sellers on the road

A **round** names who goes, on which weekday, every how many weeks, and which customers in which order. "My round" (`/sell`) shows the seller the next seven days on the phone. In a shop they write down an order, or that nobody ordered, that it was closed, or that nobody was there. Everything works without a connection and is sent later, once.

- The phone shows the prices it knew. The real prices come from the price lists and offers when the order arrives.
- An order from the road is a draft. The office confirms it.
- The report "Rounds of sellers" compares planned visits with visits that were made, and shows what they brought.
## Contract obligations

Use **Contract obligations** on a customer contract to record a commitment, its owner and its due date. Overdue commitments that you can read appear in the morning queue. Add a description of the evidence or the reference to a supporting document before recording completion.
