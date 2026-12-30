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
- [x] Block new orders, with a reason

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
- [x] Map view and address lookup connector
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
## Account credit across sites

Link each buying site to its account using **Part of**. On the account, enter its credit limit and enable **Share this credit limit with child sites**. Sales considers posted receivables and confirmed unbilled orders across the account. A site with its own limit must fit both limits. A nested account with shared credit enabled has its own pool. Orders and invoices stay on the contacts that placed them.

Open the contact you want to keep and choose **Merge** beside a possible duplicate. Review the child-site counts and check the accounts' credit terms if the review shows a difference. If someone edits either contact before confirmation, open the review again. The archived contact still holds its own history.

## Scheduled catalogue releases

Set a draft item's **Scheduled release date**. Another staff member with release approval reviews it. Approval for a future date keeps it in draft until the daily job publishes it. Approval for today publishes it immediately. A scheduled item is unavailable in the price lookup and in new sales lines until released.

## Prices that change on a day

A price with a first or last day changes at midnight where the company is, in Sales, in the online store and at the till at once. Tills learn the prices of the next 14 days ahead, so one that is offline that morning still sells at the right price.

## The map

- Each address of a contact can have a latitude and a longitude. **Contacts, Map** shows everybody you may see who has one. Contacts close together become one point with a number.
- Without any setup the map has no streets. Whoever runs the app can add them with `MAP_TILES_URL`, the address of a tile service with `{z}`, `{x}` and `{y}` in it. The browser gets the pictures from this app, so the service does not see who looks at what.
- With `MAP_FIND_URL`, the address of a search service that answers like Nominatim, a contact has the button **Find on the map**. It sends that one address to the service, shows up to five places, and a person chooses. Nothing is looked up by itself, and names of customers are never sent.
- Public services have rules about how much one may ask and what has to be shown beside the map. Read them first, or run a service of your own. `MAP_CREDIT` changes the line under the map.
