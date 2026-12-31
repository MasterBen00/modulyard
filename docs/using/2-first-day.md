# Your first day

You will make your own company, buy ten chairs, sell four and get paid. It takes about half an hour. Afterwards you know how the whole app works, because every module works the same way.

This page uses the modules Purchasing, Stock, Sales and Accounting. The wholesale kit and the whole app have them. With only one module, do parts 1 and 2 and then open the guide of your module in the [list](README.md#how-to-do-the-everyday-jobs).

You need a running app. If you have none, [set it up](1-set-up.md) first.

## 1. Make your company

Is your app made with `--empty`? Then you made your company when you created your account. Do only step 3.

1. Click the name of the company at the top left and choose **New company**.
2. Type the name, choose your country, and go on.
3. Check the currency, the time zone and the start of your financial year. Choose **Finish setup**.

The sample company is still there. Click the name at the top left to change between them. Use the sample to practise and yours for real work.

The home page now shows your **First steps**: what a new company does first in each part of the app. A step ticks itself when you have done it. Do only what you need. **Hide** takes the list off the home page, and **Settings**, **First steps** always has it. Only owners see it.

## 2. Fill in the basics

All of this is in the menu under **Settings**.

| Page | What to do |
|---|---|
| **Company** | Add your logo and colour, and what stands on your invoices |
| **Members** | Choose **Invite someone**, type their email and pick a role. On your own computer the invitation goes to the test mailbox, not to them |
| **Roles** | See what each role may do. New staff usually get **Staff** |
| **Document numbers** | See how your invoices will be numbered |
| **Your account** | Turn on two-step login |

## 3. Set up the money

1. Open **Accounting**, **Accounting settings**.
2. Choose a chart of accounts. This is the list of places money can be, such as the bank, sales and rent. **General** is right for most countries.
3. Choose **Set up accounting**.

Do you charge sales tax? Look under **Items and prices**, **Tax groups**. Add your rate if it is not there. Ask your accountant which rates apply to you.

## 4. Add your first product

1. **Items and prices**, **Units**, **Add unit**: name `Piece`, short name `pc`. Save.
2. **Stock**, **Warehouses**, **Add warehouse**: name `Main store`. Save.
3. **Items and prices**, **Items**, **Add item**. Fill in:
   - **Name:** `Oak chair`
   - **Kind:** Goods, because you keep it in stock. Work that you do is a Service
   - **State:** Active
   - **Counted in:** Piece
   - **Sales price:** `80`
4. Choose **Save**.

![A new item with its name, kind, state, unit and price](images/item.webp)

## 5. Add a supplier and a customer

Open **Contacts**, **Contacts** and choose **Add contact**, twice:

- `Northwood Supply`, kind Organisation, tick **Supplier**
- `Juniper Cafe`, kind Organisation, tick **Customer**

## 6. Buy ten chairs

1. **Purchasing**, **Purchase orders**, **Add purchase order**.
2. Choose the supplier. At **Deliver to**, choose `Main store`.
3. Choose **Add a line**: Oak chair, quantity `10`, price `45`. Save.
4. Choose **Place order**. It gets a number, such as PO-2026-0001.
5. **When the chairs arrive:** under **Made from this** on the order, open the goods receipt and choose **Receive**. You now have 10 chairs in stock.
6. **When the bill arrives:** go back to the order and choose **Start a bill**. Open the bill, type the **Supplier's number** that is on the paper, save, and choose **Post**.
7. **When you pay it:** choose **Pay this bill** on the bill, choose the bank account, save, and choose **Post**.

![A purchase order after it was placed](images/purchase-order.webp)

## 7. Sell four chairs

1. **Sales**, **Quotes**, **Add quote**. Choose the customer, add a line with Oak chair and quantity `4`, and save. The price fills itself in.
2. Choose **Finish quote**, then **Email to customer**. The customer can accept it from the email. If they said yes on the phone, choose **Customer accepted**.
3. A draft order was made for you. Open the tab **Linked** at the bottom of the quote, then the order, and choose **Confirm order**.
4. **When the chairs leave:** open the delivery under **Made from this** on the order and choose **Deliver**.
5. **To bill them:** on the order choose **Start an invoice**, open the invoice, look through it, and choose **Post**.
6. **When the money comes in:** choose **Receive payment** on the invoice, choose the bank account, save, and choose **Post**.

![A sales order with its lines and what is still to do](images/sales-order.webp)

In a hurry? You can start at **Sales orders** without a quote.

## 8. See what happened

- **Items and prices**, **Items**, Oak chair: 6 left in stock.
- **Reports**, **All reports**, Profit and loss: what you earned. Click any number to see where it comes from.
- **Home**: what needs your attention. It may say that your bank account is below zero, because you paid 450 and got 320. Your real bank balance goes in under **Accounting settings**, **Opening balances**.

## Three rules that explain everything

1. **A draft can be changed. A posted document cannot.** Posting puts it in the books. To correct one, start a credit note or use **Settings**, **Undo**. The app adds a correction and never hides the mistake.
2. **One document makes the next.** Quote, order, delivery, invoice, payment. Use the buttons, and you never type the same thing twice.
3. **Every document knows its family.** The tab **Linked** shows what came before and after.

## Bring in what you already have

Do not type hundreds of customers by hand. See [Bring in your data](3-around-the-app.md#bring-in-your-data).

Next: [Find your way around](3-around-the-app.md)
