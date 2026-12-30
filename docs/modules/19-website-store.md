# 19 Website and online store

A company website and shop that share products, prices, stock and customers with the rest of the business.

**Used by:** shop owners, content editors, online customers. **Needs:** 01, 05.

## V1

**Website**
- [x] Page editor with ready-made blocks, preview, draft and publish
- [x] Six designs with logo, colours and fonts, and 12 smaller choices for the look, with a preview for computer and phone
- [x] Blocks for a slideshow, a video and a countdown
- [x] A product list for Google, Facebook and Instagram
- [x] Menus, header, footer, forms and blog
- [x] Search engine titles, descriptions, sitemap and redirects
- [x] Fast, accessible pages that work on phones

**Store**
- [x] Category and product pages, variants, images and related items
- [x] Search, filters and sorting
- [x] Cart that survives a return visit
- [x] Guest and account checkout
- [x] Delivery areas, charges and collection from a shop, with times to choose
- [x] Cash on delivery, bank transfer and a test payment method
- [x] Coupons and price lists from Sales
- [x] Customer account: orders, addresses, invoices, returns
- [x] Order emails and tracking page
- [x] Reports: visits, conversion, abandoned carts, best sellers

## How V1 works

- The website is at `/s/<address>`. The server draws every page, so pages open fast, work without scripts and can be read by search engines.
- A page is a list of blocks. Saving changes only the draft; visitors see the page as it was last published.
- Products are items of the catalogue. Their price, tax and stock stay there; the store adds an address, texts and pictures.
- An online order is a normal sales order with a store part beside it. Goods are held from the moment of ordering. A bank transfer that does not arrive in time ends the order and frees the goods.
- **Test payment** moves no money, but the order counts as paid in the books. Turn it off before selling for real.

**Limits:** payment by card needs your own account at a [payment service](02-accounting.md#getting-paid-online). Pictures at most 3 MB; the browser makes larger photos smaller first. Visits are counted without cookies, so one person on two devices counts twice. The website can be light, dark, or follow the visitor's device, under Website settings, Look. Your logo and pictures are not changed, so check that a dark logo can still be seen on the dark look.

### The look

Under Website settings, **Look**, choose one of six designs: Clean, Fashion, Food, Electronics, Home and living, or Playful. A design sets the colour, the letters and the corners that suit it, and how products, pictures and the menu are arranged. Then change what you like:

- your logo, colour, letters, corners, and light, dark or as the visitor's device is set;
- a line of news above everything, such as "Free delivery this week", and where it leads;
- under **More about the look**: headings, size of text, background, width, space, the bar at the top, the menu, buttons, products, shape of pictures, products in a row, and the bottom of the page.

The preview shows your first page while you choose. Visitors see it only after you save. Changing the design never touches your pages, texts or products. Each of your [websites](#more-websites-of-one-company) has its own look.

### Blocks that move

- **Slideshow**: pictures with words and a button. It can go on by itself; it stops when somebody points at it, and never moves for visitors whose device asks for less movement.
- **Video**: the address of a video on YouTube or Vimeo, or a video file. Nothing is loaded from the other service until the visitor presses play, so it sets no cookies before that. Say in your privacy page that you use it.
- **Countdown**: counts down to a moment, and is gone from the page after that. It changes no price. Give the offer the same end in the price list or the coupon, or customers see an offer that has ended.

### Products in Google, Facebook and Instagram

Turn on **Give out a list of all products** in Website settings. You get an address. The other service reads it again and again, so prices and stock there follow your store.

1. The website must be open, on its own https address.
2. Google: in your Merchant Center account, add products from a file at a link, and paste the address.
3. Facebook and Instagram: in Commerce Manager, make a catalogue, choose a data feed with an address, and paste it there.

A product needs a picture and a price to be in the list. Brand and barcode are not needed for each product, but Google finds and shows products with them more easily, so fill them in on the item. The services check your shop and products by their own rules, and both need your own account. We checked the list against their guides, not yet with a live account.

### Times to collect

On a way of delivery where customers collect, tick **Customers choose a time to collect it**. Then set the first and last time, how far apart the times are, how long you need to prepare, how many days ahead people can order, the days you are closed, and the most orders for one time. A full time is no longer offered. The time is on the order, in the email, and on the list of the till, which shows who comes next.

### What a customer sees

- A search field and all categories are at the top of every page. Suggestions with picture and price appear while somebody types. A word with a mistake in it finds what comes nearest, and says so.
- Next to a list are the brands and the **facts** of its products, such as colour or size, each with a number. Choose as many as you like. Give your products facts, and the filters appear by themselves. The names must be written the same way each time: "Colour" and "Color" make two filters.
- Sizes and other variants are buttons, up to 12. More become a list.
- Delivery, its price and how long you take back goods stand beside the basket button. They come from Website settings.
- "Popular now" and "Best sellers" use what was sold in the last 90 days. Mark products for the first page to put them in front.

### A large store

The store keeps a list of its own with everything a page needs: price, sale, stock, stars and what sold. A change of a price, the stock or a product is there within a few seconds. Without that list every page would have to work it all out again.

Measured on one desktop computer that also ran the database, with 200,000 products, 400 categories and 500 brands:

| Page | Time for one visitor |
| --- | --- |
| First page, product, category, filters, any page of a list | 0.02 to 0.1 seconds |
| Search, also with a mistake in the word | 0.05 to 0.4 seconds |
| 200 visitors asking at the same moment, all kinds of pages | 700 pages a second, most within 0.8 seconds |

Your server will differ. What helps a busy store:

- Give the database a computer of its own when the first one gets busy, and set `DB_CONNECTIONS` (20 to begin with) higher on a strong one, in `deploy/server.env`, or in `.env` on your own computer.
- Put a service such as Cloudflare in front. Pictures and styles may be kept there for a year, because their address changes with them. Pages are never kept, so prices and baskets are always right.
- Pictures are made in three sizes by themselves, so a phone loads a small one.
- Search engines get the products in parts of 25,000 at `/sitemap.xml`.
- One internet address can open 12,000 pages in 10 minutes. That is enough for a large office and stops programs that copy the store.

What a very large business still has to add: a connection to couriers that EasyPost does not reach (see 21). [Your own connector](../guide/3-extend.md) says how a developer does that.

## Full

- [x] Several websites from one company
- [x] Business customer store with approved buyers, own prices and quick order
- [x] Page versions and scheduled publishing: the last 50 published states can come back, and a day can be chosen. Publishing is a right of its own
- [x] Abandoned cart reminders, with permission
- [x] Wish lists, and reviews with moderation
- [x] Questions about a product, and comparison
- [x] Pre-orders and back-in-stock alerts
- [x] Gift cards and digital products
- [x] Selling subscriptions, bookings and rentals: a page block shows what is open to customers, and each has its own page to go on. New customers can start a subscription by themselves
- [x] Multi-seller marketplace: sellers, commission, payouts and disputes
- [x] Tests between two versions of a page: half of the visitors see the changes, without cookies, and the result says when it is too early to tell
- [x] Rules for orders to look at first, with a person who decides. A delivery made in the stock module itself is not stopped, only warned about
- [x] Storefront API for custom designs and mobile apps
- [x] Privacy-friendly visit counts without cookies, and a cookie page. The site sets only the two cookies it cannot work without, so there is nothing to choose

### Basket reminders

Turn it on in Website settings. A box at the checkout, never ticked beforehand, asks for one email if the basket is left behind. It goes out on a morning, 12 hours to 7 days after the last change, once for a basket and at most once a week for an address, and not to somebody who ordered since. The link brings back the goods only, never the name or address.

### Questions, facts and comparison

- **Questions**: visitors ask below a product. Write the answer in **Product questions**, then send it by mail only, or send it and show it on the page. The name of who asked is never shown, and the mail goes out once. A question that waits more than a day appears under things to look at.
- **Facts** of a product, such as weight or material, stand on its page. Up to 4 products can be compared side by side by price, stock, brand and these facts.

## Must always be true

- The server calculates the price; a price sent by the browser is never trusted.
- One checkout creates one order, even after repeated clicks or payment messages.
- The last item cannot be sold to two customers.
- An unpaid order releases its stock after a set time.
- A customer sees only their own orders.

## Explain it

Checkout shows how each price, discount, tax and delivery charge was reached.

## Main records

Site, Page, Page version, Theme, Menu, Cart, Checkout, Store order link, Review, Seller, Seller payout.

## Reviews, wishes and things that are sold out

Only somebody who bought a product, whose order was sent, and who signed in with the same email can write a review, once for each product. Staff see it under Reviews first, show it or not, and can answer below it. Hide reviews that are rude or not about the product, not those that are only bad: in many countries it is against the law to show only the good ones.

Signed-in customers can keep a list of products for later. For something sold out, anybody can leave an email address. The morning after it is back in stock they get one mail, and the address is deleted. It is also deleted after a year. The mail keeps nothing aside for them.

## Things that are not sent

**Downloads.** Add the product as a service, put it online, then add a **Download** under Website: choose the product and attach the files to it. Say for how many days and how often each file can be loaded, or leave both empty. The files appear on the page of the order as soon as it is paid. A file added later is there for earlier buyers too, as long as their days are not over. Whoever has the link of an order can load its files, so customers should keep it to themselves.

**Gift cards.** Set them up at the till first: an item that stands for a gift card, and how long cards are valid (Till settings). Put that item online like any product. For cards of several values, make variants of it. After payment the customer finds a code on the page of the order. The same cards work at the till and online.

- An order with only such things asks for no address and no way of delivery, and is done once it is paid. It cannot be paid in cash.
- Before buying a download the customer ticks that they want it at once and cannot send it back after that. Rules about this differ between countries, so ask a local adviser if the sentence is enough.
- Coupons do not make gift cards cheaper.
- At the last step customers can enter one gift card. It pays what it can, and they choose another way to pay for the rest.
- Selling a card is no income: the money is owed until the card is used. Using a card counts as money paid ahead, and the invoice takes it. If the order is cancelled, the money goes back on the card.
- An order cannot be cancelled when the gift card it gave was used already.

## Other sellers in your store

Set the rules under Website, Marketplace. Then businesses can ask on the page `/sell` of your website, or you add them under Sellers. "Let them sell" makes them a supplier and gives them the portal. There they offer products, change prices and numbers, see what to send and to whom, and answer when something is wrong. They can send a picture with it. A new product stays hidden until you check it, add its tax and put it online.

- **An order** can hold your goods and those of several sellers. Each seller gets their part once the order is paid, so paying at the door or later is not possible for it. When the last part is on its way the order counts as sent.
- **Troubles.** For 60 days a customer can say on the page of the order that something is wrong. Asking to send something back opens one too. The seller answers, you decide what it costs the seller, and both get your words. Money for the customer is given back as with your own goods.
- **Payout.** "Pay out" on a seller takes everything that was sent long enough ago and has no open trouble. It makes a draft bill: sold, less commission, less what was taken back. Amounts are without tax, so add the tax the seller charges you.

**Limits.** You are the one who sells to the customer, and the books show it like that. Whether only your commission may count as income, and who owes the tax on a marketplace, depends on your contracts and country: ask an accountant. The delivery charge stays with you. A coupon also takes off the seller's part. Variants of one product share one number of pieces. A seller adds one picture for each product; you can add more.

## More websites of one company

Add one under Website, Other websites, for example for each brand. It has its own address, name, look, menus, contact details, pages, posts and moved addresses. "Make the first pages" writes a home, an about and a contact page to start from. Choose in a page which website it belongs to; empty means the main one.

An other website sells everything in the store, or only one brand, or one category with all below it. A product can also be only on one of them. Prices, coupons, payment, delivery, returns and customer accounts are the same everywhere, so what differs in money needs a company of its own. Baskets are separate. An order remembers its website, and its emails lead back there. In the visits report, pages of the other websites start with their address.

## Business customers

Choose under Website settings who can buy: everybody, everybody and business customers, or **only business customers**. In the last case visitors still see your pages, but no prices, and they cannot order.

1. A business asks for access at `/trade` on your website. Put a link to it in the menu.
2. You find it under Website, **Business customers**. Choose the contact it belongs to, or leave that empty to make a new one, then press **Let them buy**. They get an email. **No access** keeps them out, also later.
3. They sign in with their email address and see the prices of that contact, from your price lists.

For each business customer you can set the largest order, and whether they may **pay later, by invoice**. Paying later stops at the credit limit of the contact: what they owe and what is still on its way both count. The invoice has the payment days of the contact, and you record the payment on the invoice.

Business customers can **order by code**: one line for each product with its code or barcode and how many, also pasted from a spreadsheet. They can give their own order number, which is on the sales order. Everybody can order the same again from the page of an earlier order.

For purchase approval, link the buyer and approver to the same contact. Turn on **Purchases need business approval** for the buyer, and **May approve colleagues’ purchases** for the approver. The buyer submits checkout from their basket. The approver reviews the items and total in **Purchase requests**. The buyer then completes checkout from that basket. Changing the basket, prices or payment method requires a new approval.

Signed-in customers can name and save a basket as a list. **Saved lists** loads items at their current prices and reports unavailable items. Items already in the basket keep their quantities.

## Your own design or app

A developer can build another website or a phone app that uses this store. Turn it on in Website settings under **Your own design or app**, and name the websites (`https://shop.example.com`) and apps (`myapp://`) that may use it. It gives out only what the website itself shows, and follows the same rules for prices, stock, limits and business customers.

Every address starts with the address of the website and `/api`. Everything is JSON, and amounts are text such as `"12.50"`, so no digit is lost.

| Call | What it does |
| --- | --- |
| `GET /store` | Name, logo, colours, currency, menus and categories |
| `GET /pages`, `/pages/{address}`, `/posts`, `/posts/{address}` | What the company wrote, in blocks. `/pages` alone is the first page |
| `GET /products?search=&category=&brand=&fact=&least=&most=&inStock=&sort=&page=` | 24 products a page. Give `brand` and `fact` more than once for several, a fact as `Colour:Red`. Sort is `sold`, `new`, `cheap`, `dear`, `stars` or `name`. The answer has the brands and facts to choose from, with how many products each has. `more` is true when there are more than the `total` of 10,000 says |
| `GET /products/{address}` | One product. The `item` of a choice goes into the basket |
| `POST /basket` | A new basket. Keep its `token` and send it as the header `Basket` |
| `GET /basket` | What is in it, what it costs, and what is still missing |
| `PUT /basket/lines` | `{"item", "quantity"}`. Sets the number, and 0 takes it out |
| `PUT /basket/codes` | `{"coupon", "giftCard"}` |
| `PUT /basket/customer` | `{"kind", "name", "email", "phone", "line1", "line2", "city", "postcode", "note", "reference"}`. Kind is `DELIVER` or `COLLECT`. Approved business buyers can supply a purchase reference. |
| `PUT /basket/delivery` | `{"way"}`, one of the `ways` of the basket |
| `POST /orders` | `{"pay", "total", "terms", "atOnce"}`. Repeat the total the customer saw. If approval is required, the response is HTTP 202 with the purchase request. Submit the same basket after approval to place the order. Repeating a successful submission returns that order. |
| `GET /orders/{code}` | The order, including its purchase reference when supplied. `payAt` is where the customer pays now, and `payTo` gives payment instructions. |
| `POST /sign-in` | `{"email", "returnTo"}`. Sends a link that works once and leads to your page or app with `token` added |
| `POST /sign-in/enter` | `{"token"}`. Gives a token for 30 days. Send it as the header `Customer` |
| `GET /customer`, `DELETE /sign-in` | Orders and addresses, and signing out |
| `GET /customer/purchases` | The signed-in business buyer's requests. Authorized approvers also see their colleagues' requests. |
| `POST /customer/purchases/{id}/approve`, `POST /customer/purchases/{id}/reject` | Record a decision as a different approver from the same business contact. |
| `GET /customer/lists`, `POST /customer/lists` | Read the signed-in customer's saved lists, or save the basket as a list with `{"name"}`. |
| `POST /customer/lists/{id}/load`, `DELETE /customer/lists/{id}` | Add available items to the current basket or delete the list. Loading preserves quantities already in the basket and returns the repriced basket, `result.skipped` item names and `result.skippedDetails` entries with `name` and `reason`. |

On the storefront, open **Saved lists** to add previously saved items at current prices. Read the message beside each skipped item. If the saved quantity is unavailable, choose a smaller quantity from the product page. An amount already in the basket stays as entered. The Store API reports `BASKET_FULL`, `UNAVAILABLE`, `QUANTITY_CHANGED` or `INSUFFICIENT_STOCK` for each skipped line.

- A problem comes with status 4xx, a `message` and the wrong `fields`. 409 means that a price or the stock changed: read the basket again and show it.
- There are no cookies. Keep the two tokens where only your app can read them.
- The list of websites stops other websites in a browser. It is no password: programs can read what everybody can read on the website.
- The practice payment page, returns, wishes and reviews are available on the hosted storefront.
