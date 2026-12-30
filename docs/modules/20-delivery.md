# 20 Delivery

Run your own drivers, or choose the best courier for each parcel.

**Used by:** dispatchers, drivers, customers, accountants. **Needs:** Contacts and Accounting.

## V1

- [x] Delivery jobs from orders, transfers, returns or manual entry
- [x] Areas, charges, time windows and daily capacity
- [x] Drivers, vehicles, working hours and load limits
- [x] Dispatch board and map
- [x] Assign by hand or suggested driver
- [x] Route with ordered stops
- [x] Driver phone screens: accept, call, navigate, arrive and finish
- [x] Offline work with safe sync
- [x] Proof by photo, signature, code or barcode
- [x] Failed delivery reasons, retry and return
- [x] Cash on delivery, driver cash balance and handover
- [x] Tracking link and customer messages
- [x] Reports: on time, failed, cost, distance and cash

## How V1 works

**Start.** Write down the place of your depot in Delivery settings, then your drivers and vehicles, and your areas with their charges and times. Nothing is filled in for you: charges are always your own. Choose under "Signs in as" which person a driver is. That person then has "My route".

**Jobs.** A job is one address with one or more parcels. Make it by hand, import a file, or press "Make a delivery job" on a stock delivery, stock transfer, order or return. A setting makes jobs by themselves when goods for a customer leave the stock, or, without the stock module, when an order is confirmed. If the source is cancelled before the driver leaves, the job is cancelled too.

**The board.** On the left is what has no driver, on the right who brings what. Drag a job onto a driver, or tick several and choose. Every suggested driver comes with the reasons: how much further they would have to drive, how full they are and whether they work that day. Warnings about weight, times and working hours never stop you.

**The map and the order.** The map is drawn by the app itself from the coordinates of the depot, areas and jobs. No outside map service is asked, so there are no streets on it and an address is not looked up: type or import coordinates, or the job uses the middle of its area. "Plan the day" shares the open jobs between the drivers and shows the result first; nothing changes until you agree. "Find a short order" does the same for one route. Both keep promised times, working hours, what fits in the vehicle and what a job asks of the driver. All distances and arrival times use straight lines and one speed for the whole company.

**Couriers.** Add courier companies with their prices by area and weight. On a job, "Compare couriers" shows the price, the days and how many parcels really arrived, the best first. Say how it ended, and the courier's page lists the cash they still owe you, less their price.

**Labels from a courier service.** Connect EasyPost under **Settings**, **Connections** with your own account there. A job that no driver has then shows **Book with a label**:

1. Check the address and the weight, and choose **Get prices**. Each courier that takes the parcel is listed, the cheapest first.
2. Choose one and select **Buy the label**. EasyPost charges your account at that moment.
3. After some seconds the job shows the parcel number and **Print the label**. The customer gets an email with a link to follow the parcel, when emails about parcels on the way are on.
4. The courier's news comes to the job by itself. "Delivered" closes the job, and a problem is told to the person who booked. For this, add the address that the connection shows as a webhook at EasyPost, with the same secret. Without it, choose **Ask how it is doing**.

**Cancel the label** asks the courier for the money back and frees the job. When a courier gives no label, the job is free again too, and you are told why. Prices come in the currency of the service. When yours is another one, you type in what it is in your currency. A job with cash to collect cannot be booked this way.

**The phone.** A driver opens "My route" in the browser, once with a connection. After that it works without one: every step is kept on the phone and sent later, in order, with a key of its own, so it counts once. The server uses the time of the phone, but never one in the future or before the route. If the office took a stop away in the meantime, the driver sees that this step was not accepted, and can send it again or remove it. "Navigate" opens a map app the driver chooses; the address goes to that app only then.

**Proof.** Each job says what is needed: a photo, a signature, the code the customer got, a scan of every parcel, any of these, or nothing. Only people who may see the job can open the pictures. The office can finish a stop for a driver without a proof, and the timeline says so.

**When it does not work.** The driver chooses a reason. Dispatch exceptions show failed attempts and overdue jobs the dispatcher can see. After the route returns to the depot, the dispatcher can choose "Try again" or "Give back" on the job.

**Cash.** The job for an online order with cash on delivery knows what the customer still has to pay; the first parcel brings the money for the whole order. What a driver collects is added to their cash and never changed. A mistake is corrected with a second line and a reason. The office counts the money and writes down a handover. Collected is always handed over plus still held.

**Customers.** They get emails when it is planned, when the driver leaves and when it is done, each with a link that shows only their parcel and the first name of the driver. A text message goes out when an SMS service is connected.

**Where drivers are.** Only when the driver allows it, only while their route is running, and only while the page is open. The places are deleted after the number of days in the settings; the distance stays.

**Limits.**

- "Plan the day" and "Find a short order" suggest an order using straight-line distances. After the order is chosen, configure `DELIVERY_ROUTING_URL` with the base URL of your OSRM service to estimate distances and arrivals along roads. The route still uses straight-line estimates when routing is unavailable or a stop has no exact position.
- A driver without working hours counts for eight hours a day when the board says how much there is time for.
- How a courier did is typed in by the office, unless the parcel was booked through a connected courier service.
- A browser cannot follow a phone with its screen off, so the distance of the phone can be too short. The kilometre reading of the vehicle comes first in the reports, and the plan counts when there is neither.
- The cost of a route is the kilometres and the other costs you enter, without wages.
- Without a connection the code of a customer is checked on the phone. It has 4 numbers, so someone with technical skill could find it out there. Use a photo or signature for valuable goods.
- Opening the page without a connection needs https.
- Scanning with the camera works in browsers that can read barcodes, such as Chrome on Android. Elsewhere, use a scanner or type the code.

## Full

- [x] Route suggestions using time windows, load, skills and slow hours, with optional road ETAs for ordered stops
- [x] Re-planning when an order or driver changes: "Plan again" on the board proposes a better way from here on, and a person decides
- [x] Courier comparison by price, speed and past results, with the cash they still owe
- [x] Live prices, labels and tracking through a courier service (EasyPost, checked against a stand-in)
- [x] Hubs, sorting, bags and transfers for courier companies: a scan says where a parcel goes next
- [x] Merchant portal, bulk parcel upload, bank-reconciled cash deposits and ledger-backed payouts
- [x] Driver pay by stop, failed stop, km, route or hour, with rates from a date. It works out the amounts and pays nothing
- [x] Cold chain: how warm goods may get, readings from the driver or a sensor, a warning at once and the list on the job; special handling shown to the driver
- [x] Customer chooses a new time or safe place
- [x] Pickup and delivery in one route, with the load on board worked out stop by stop. What goes from one customer to another passes the depot
- [x] Damage and loss claims with decision emails and linked merchant compensation payments
- [x] Vehicle check before departure
- [x] Delivery promise based on real capacity: the hours of the drivers, how long a stop took before, what the vehicles carry and the room in the area. The online store can name the first day

## How hubs and merchants work

- Give each **area** the hub that delivers there. At "Scan at a hub", every scan says in large letters where the parcel goes next and puts it in the open bag for that hub. A hub can have ways that go through another hub.
- Close the bags, make a **trip between hubs** and let it leave: all closed bags for that hub go along. At the other end scan each bag, then each parcel inside. "The rest is missing" marks what was not there; a later scan anywhere finds it again.
- A parcel that is moving, missing or in a bag cannot leave with a driver or courier.
- A **merchant** is a contact that sends parcels with you, with its own charges, a part of the cash you keep, and a part of the charge for parcels that come back. In the customer portal they add parcels one by one, or paste up to 500 rows from a spreadsheet, and see where each one is.
- A **payout** takes every parcel that ended and was not settled yet: the cash collected less your charges. It can start by itself every so many days, always as a draft. Below zero, the merchant owes you.

### Cash for your own sales

Open the handover as Accountant and choose **Post to Accounting**. Say where the money is now, the cash box or a bank account. Each job then books a payment of its customer: it pays the invoice of the order, or marks the web order as paid. What comes before the invoice stays as money paid ahead. When somebody wrote the payment on the invoice already, nothing is booked again. A job without a customer cannot be booked, so choose one on the job.

### Settle merchant cash in Accounting

1. Enable **Reconcile deposits and post payouts in Accounting** when setting up a merchant. Existing merchants with an established payout history keep their original settlement method.
2. At the Cash desk, count the driver's merchant cash as a separate handover. Open the completed handover as Accountant and choose **Post to Accounting** after depositing the cash. Check the parcel allocation and select the bank account in the company currency.
3. Import the bank statement and match the deposit to the entry from the handover. Start the payout and review its cash, fees and balance. Use **Post merchant payout** after arranging any bank payment. A negative payout posts the amount owed by the merchant to receivables.
4. Open **Merchant statement** to trace deposits, payouts and approved claim payments to the accounting entries. An approved merchant claim has a separate **Post claim payment** action.

An increase after payout appears on a later payout as a cash correction using the original cash fee rate. A reduction below already deposited cash is blocked so Accounting can review the original posting. The posting actions record bank activity. Arrange any transfers with the bank.

## How another day and the vehicle check work

- When it is switched on, a customer can **choose another day** behind their link, up to 3 times, and only while no driver is on the way. They see the days and times with room in their area. The job leaves its route, and whoever planned it is told. They can also say where to leave the parcel.
- The settings hold a list of points for the **vehicle check**. The driver answers every point before the route starts, also without a connection. A problem is sent to the planner and stays as a warning on the vehicle's routes until someone says it is solved. The office can start a route without a check.

## Must always be true

- A parcel is with one driver or place at a time.
- A finished delivery is recorded once, including after offline work.
- Cash collected equals cash handed over plus cash still held.
- Driver location is recorded only during work, and removed after a set time.
- A tracking link shows no other customer's details.

## Explain it

A late delivery shows its timeline and the stop or change that caused the delay.

## Main records

Delivery job, Parcel, Driver, Vehicle load, Route, Stop, Attempt, Proof, Cash collection, Handover, Hub, Claim.
