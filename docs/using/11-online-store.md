# Open your online store

From an empty company to a shop that customers can use. You need an app with the module **Website**. The kit **Online shop** has it.

## 1. Set up the shop

Open **Website**, **Website settings**:

1. Type a **Name** and an **Address**, such as `my-shop`. Your store is at `/s/my-shop`.
2. Under **Look**, choose a **design**, such as Fashion or Food. Then change the logo, colour, letters and more, and watch the preview. Fill in your email, phone and opening hours. [More about the look](../modules/19-website-store.md#the-look).
3. Tick **Customers can order online**. The settings for the store appear below it.
4. Choose the **Ways to pay**, see step 3 below. Save.
5. Choose **Make a first version** at the top. You get a first page, a page about you and a contact page. Open them under **Pages and posts** and add blocks: a slideshow, products, a video, a countdown, questions and more.

## 2. Add your products

1. In **Items and prices**, add your items with a price and a picture. Many at once? [Import a spreadsheet](3-around-the-app.md#bring-in-your-data).
2. In **Website**, **Add products**, tick what you want to sell.
3. Give products **facts**, such as colour or size. Customers can then filter by them.
4. With the module **Stock**, receive your goods first. The store shows only what is there.

## 3. Payment

| Way | Ready? | How it works |
|---|---|---|
| Cash on delivery, or at collection | Yes | You take the money when the goods arrive |
| Bank transfer | Yes | The order waits until you say that the money is here. Unpaid orders end by themselves |
| Test payment | Only for trying | No money moves, but the order counts as paid. **Turn it off before you open** |
| Card, or a mobile wallet | Yes, with your own account at Stripe or SSLCommerz | [Connect it](8-money.md#get-paid-online), then tick **Card and other online payments** in the website settings. The order counts as paid when the service says so |

## 4. Delivery

Open **Ways of delivery** and add at least one, with its price and where it goes. Collection from your shop is one too, and customers can [choose a time](../modules/19-website-store.md#times-to-collect). Without any, the checkout does not ask how the goods get to the customer.

With the module **Delivery** you can plan your own drivers, or [buy labels from couriers](../modules/20-delivery.md) through EasyPost with your own account there. Another courier service needs a [connector](../guide/3-extend.md#a-connector-for-a-real-service) that your developer makes.

> **Payment, couriers, text messages and other outside services always need your own account.** Stripe, SSLCommerz, EasyPost, eBay and Twilio are built in: you only type in your keys. For any other service, a developer writes a small connector. See [which services are ready](../modules/21-connections.md#what-is-ready-and-what-you-bring).

## 5. The rules of your shop

In **Website settings**, under **Store**:

- **Prices include tax**, or the tax is added at the checkout.
- **Customers can ask to send something back for, in days.** 0 turns it off.
- **Address of your terms.** Customers must accept them before they order.
- **Who can buy:** everybody, also businesses with their own prices, or only businesses.

Add pages for your terms, privacy and returns under **Pages and posts**. The law where you sell says what must be in them.

## 6. Try it as a customer

1. Tick **The website is open** and save.
2. Publish your pages: open each one and choose **Publish**.
3. Open the store in a private window, put something in the basket and order it.
4. Find it under **Online orders**. Deliver and bill it like any other order.

Emails to customers, such as the order confirmation and the sign-in link, stay in a test mailbox while the app runs on your own computer.

## 7. Go online

On your own computer the store has an address with `localhost`, which nobody else can open. For real customers:

1. [Put the app on a server](../guide/9-on-a-server.md) with your own domain, or [host it without Docker](../guide/10-without-docker.md).
2. [Connect a mail service](../guide/11-email.md), so customers get their emails.
3. A server starts empty. Make your company there and do steps 1 to 5 again, or bring your data with a backup.

| With the domain `shop.example.com` | The address |
|---|---|
| Your store, for customers | `https://shop.example.com/s/my-shop` |
| Sign-in for you and your team | `https://shop.example.com` |

The part `/s/my-shop` always stays. A store without it needs [your own design](https://modulyard.baniamin.com/docs/modules/website-store/#your-own-design-or-app), built by a developer.

## Before you open

- Test payment is off.
- If you take cards: one small real payment went through, and you gave it back.
- An order you placed yourself arrived, with its emails.
- Prices, tax, delivery and stock are right.
- Terms, privacy and returns are published.
- A backup is made each night.

## Every day

| To | Open |
|---|---|
| see new orders | **Website**, **Online orders** |
| see visits and what sells best | **Reports** |
| make a sale | **Items and prices**, price lists |
| answer reviews and questions | **Website** |
