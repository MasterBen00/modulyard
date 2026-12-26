# 01 Contacts and catalogue

One shared list of who you deal with and what you buy or sell, so no module keeps its own copy.

**Used by:** every team. **Needs:** 00.

## V1

**Contacts**
- [x] People and organisations, with several people in one organisation
- [x] One contact can be a customer, supplier and employee together
- [x] Several addresses, phones and emails, each with a purpose
- [x] Bangladesh division, district and upazila fields (typed in; ready-made lists come with the Bangladesh pack)
- [x] Tax numbers, currency, payment terms and credit limit
- [x] Tags, account owner, and segments as shared saved views
- [x] Duplicate warning, and merge that keeps all history
- [x] One timeline of everything that happened with a contact
- [x] Block new orders, with a reason (sales checks it from Stage 5)

**Catalogue**
- [x] Goods, services, bundles and non-stock items
- [x] Categories, brands and tags
- [x] A picture for each item, in lists and on the till
- [x] Variants such as size and colour, created in bulk
- [x] Codes and barcodes, including one per pack size
- [x] Units and conversions, such as buy by carton and sell by piece
- [x] Sales price, cost, and tax group
- [x] Account group (item accounts in accounting)
- [x] Price lists by customer, quantity, currency and date
- [x] Draft, active and discontinued states
- [x] Bulk price update with preview

## Full

- [x] Contact relationships and company group structure
- [x] Bank details with approval before a change is used
- [x] Marketing and privacy consent with source and date (kept by the marketing module)
- [ ] Map view and address lookup connector
- [x] Contact scoring from sales, payment and support history: customer health in CRM, and a report that groups customers into best, regular, new, at risk and lost
- [x] Custom attributes per category, with custom fields that count only for some categories
- [x] Product documents, certificates, warranty terms and replacements
- [x] Label and barcode printing
- [x] Prices worked out from the cost, rounded; a least margin for each category that a list keeps by itself or needs approval to go below
- [x] A supplier's own price list read from a file: items found by code or barcode, old, new and other suppliers' prices side by side before saving
- [x] Product completeness score

## How groups, papers and completeness work

- A contact can be **part of** an organisation, such as a branch of a holding. It can never be part of itself, not even around a few corners, and merging two contacts never makes a circle.
- A **connection** says what one contact is of another: owner, agent, guarantor. The contact page shows the group, the people who work there and these connections together.
- An item keeps its **certificates** with the day they run out. The files are under Files. The morning list names those that run out within 30 days.
- An item can name what to **sell instead**, and its warranty in months.
- **Completeness** counts eight points: code, category, description, price, tax, picture, barcode and cost. Services need no barcode, and bundles no cost. Every point counts the same.

## Must always be true

- Changing a price or address never changes an issued document.
- Merging contacts loses no transaction and can be traced.
- A unit used in transactions cannot have its conversion changed.
- A barcode finds only one item and pack within a company.

## Explain it

Click a price to see the list, quantity rule, dates and discount that produced it.

## Main records

Contact, Address, Contact role, Item, Variant, Unit, Barcode, Category, Price list, Price rule, Tax group.

## Bank accounts of contacts

Thieves write in the name of a supplier that its bank account has changed. So an account is only used after a second person approved it, and only after somebody wrote down how it was checked. Call the supplier on a number you already had, not one from the message. An approved account is never changed: add a new one, and it replaces the old one when it is approved. The app checks the check digits of an IBAN. It cannot know whether an account belongs to the contact.

A payment run shows a list for the bank with these accounts, and a plain CSV file. It is not in the format of any one bank. Contacts without an approved account are marked and are not in the file.
