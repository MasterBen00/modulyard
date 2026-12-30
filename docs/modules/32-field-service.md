# 32 Field service

A planning board and a map, technicians with a checklist on their phone, prices that customers accept, parts from the van, service plans, and a page for every visit. For companies that go to their customers: heating, air conditioning, electricity, plumbing, lifts, kitchens, cleaning and more.

**Used by:** whoever plans the visits, technicians, the service manager, accountants and customers. **Needs:** 01, 02. Works with stock (03) and HR (12).

The [help desk](09-helpdesk.md) has small visits for a support team that goes out now and then. This module is for a company that lives from visits. Use one of the two.

## What it does

- [x] Places of customers, with how to get in, whom to ask for, and where they are on the map
- [x] Equipment at each place, with its serial number, the warranty of its maker and everything that was done to it
- [x] Your own kinds of visits, each with minutes, a price, a price for each hour, the skills it needs and a checklist
- [x] A board for the day and the week: drag a visit to a person and an hour. A map shows the same visits
- [x] Free times that fit: the hours of each technician, leave and holidays, their skills, and how far the visits before and after are
- [x] Nobody is planned twice at the same time, and nobody begins at two places
- [x] Technicians see their day on the phone, with the way there, the phone number, and the key at the porter
- [x] On the way, I am there, a pause, and done. The customer hears of it by email, and by text message when you want that
- [x] A checklist with answers that must be given, photos before and after, and notes
- [x] Parts leave the van when a visit is finished, and go back when it is opened again, with batch and serial numbers
- [x] The price goes out by email. The customer says yes on their phone, or signs on the phone of the technician
- [x] Nothing is finished above what the customer agreed to, or the amount they allowed. Work by the hour is counted from the clock
- [x] A report for the customer with what was found, the checklist, photos and your advice
- [x] What is not finished makes the next visit by itself. So does a door that nobody opened
- [x] Service plans that make their visits in time and charge a price every so many months, with or without parts and extra calls
- [x] Warranty on your own work: when the fault is back in time, the customer does not pay
- [x] A page where customers ask for a visit, and a page for each visit with messages, photos, another day, payment and stars
- [x] Begin with eight kinds of visits and their checklists; you write the prices
- [x] Reports: by kind, technicians, service plans and what they earn, equipment with many faults, parts used

## Must always be true

- A technician has at most one visit at a time, also when two people plan at the same moment.
- A visit that somebody began is not moved or cancelled.
- A visit is finished only when every question that must be answered is answered, and the customer agreed to the price.
- The charges of a visit are on its bill once, also when it is opened again and finished again.
- A plan makes one visit for each date and charges each period once.
- How to get into a place is shown only to the desk and to whoever goes there, and never on the page of the customer.
- A price the customer sees was sent by you. What somebody is still typing is not shown.

## Start in ten minutes

1. **Field service settings**: press **Add them** for the usual kinds of visits, and write your terms.
2. **Kinds of visits**: a price for each. Leave the price for an hour empty when the price is fixed.
3. **Technicians**: who goes to customers, with their hours and skills. With the stock module, choose the van that their parts come from.
4. **New visit**: choose the place and the kind, and plan it on the **Planning board**.
5. Turn on the page for customers and put its address on your website.

Whoever plans works on the **Planning board**, technicians on **My visits**.

## How it works

- **The way of a visit.** To be planned, Planned, On the way, At work, Done. It is planned as soon as it has a person and a time.
- **Free times** look two weeks ahead from the day you choose. People with the right skills come first. The distance is a straight line between two places on the map, so it is shorter than the road.
- **Places on the map** need a latitude and a longitude. Type them, or press **Find on the map** when whoever runs the app chose a [map service](21-connections.md).
- **The price** is the sum of the lines, with tax. Time is added when the visit is finished: the minutes since **I am there**, without the pause, in the steps from the settings.
- **Who pays.** The customer, a service plan or your own warranty. With a plan, the work is free, and parts are too when the plan says so. The reports still show what it was worth.
- **Service plans** make a visit so many days before it is due, and somebody plans it. Each charge waits under **Bill** of the plan until you make the invoice.
- **The page of a visit** has a secret address and works without a password. When it gets into wrong hands, make a new one.

Limits: Modulyard does not work out a route on the road and does not know the traffic. It does not follow technicians with GPS. A visit needs a connection when it is written down; the pages do not work without one. Emails need your own mail account, card payments your own payment account, and text messages a connected [text service](21-connections.md).

## Main records

Visit, Place of a customer, Equipment of a customer, Service plan, Technician, Kind of visit.
