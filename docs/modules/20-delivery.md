# 20 Delivery

Run your own drivers, or choose the best courier for each parcel.

**Used by:** dispatchers, drivers, customers. **Needs:** 01.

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

**The phone.** A driver opens "My route" in the browser, once with a connection. After that it works without one: every step is kept on the phone and sent later, in order, with a key of its own, so it counts once. The server uses the time of the phone, but never one in the future or before the route. If the office took a stop away in the meantime, the driver sees that this step was not accepted, and can send it again or remove it. "Navigate" opens a map app the driver chooses; the address goes to that app only then.

**Proof.** Each job says what is needed: a photo, a signature, the code the customer got, a scan of every parcel, any of these, or nothing. Only people who may see the job can open the pictures. The office can finish a stop for a driver without a proof, and the timeline says so.

**When it does not work.** The driver chooses a reason. At the end of the route the parcel is at the depot again, and the board offers "Try again" or "Give back", with advice from the reason and the number of tries.

**Cash.** The job for an online order with cash on delivery knows what the customer still has to pay; the first parcel brings the money for the whole order. What a driver collects is added to their cash and never changed. A mistake is corrected with a second line and a reason. The office counts the money and writes down a handover. Collected is always handed over plus still held.

**Customers.** They get emails when it is planned, when the driver leaves and when it is done, each with a link that shows only their parcel and the first name of the driver. A text message goes out when an SMS service is connected.

**Where drivers are.** Only when the driver allows it, only while their route is running, and only while the page is open. The places are deleted after the number of days in the settings; the distance stays.

**Limits.**

- Handing over cash books nothing in accounting. Record the customer's payment on the invoice as usual.
- "Plan the day" and "Find a short order" give a good order, not one that is proven to be the best. Distances are straight lines, so set the usual speed and the slow hours with care.
- A driver without working hours counts for eight hours a day when the board says how much there is time for.
- How a courier did is typed in by the office. Nothing is asked from the courier's own system.
- A browser cannot follow a phone with its screen off, so the distance of the phone can be too short. The kilometre reading of the vehicle comes first in the reports, and the plan counts when there is neither.
- The cost of a route is the kilometres and the other costs you enter, without wages.
- Without a connection the code of a customer is checked on the phone. It has 4 numbers, so someone with technical skill could find it out there. Use a photo or signature for valuable goods.
- Opening the page without a connection needs https.
- Scanning with the camera works in browsers that can read barcodes, such as Chrome on Android. Elsewhere, use a scanner or type the code.

## Full

- [x] Best route using time windows, load, skills and slow hours. Distances are straight lines; live traffic needs a map service
- [x] Re-planning when an order or driver changes: "Plan again" on the board proposes a better way from here on, and a person decides
- [x] Courier comparison by price, speed and past results, with the cash they still owe
- [x] Hubs, sorting, bags and transfers for courier companies: a scan says where a parcel goes next
- [x] Merchant portal, bulk parcel upload and payouts. Payouts book nothing in the accounts
- [x] Driver pay by stop, failed stop, km, route or hour, with rates from a date. It works out the amounts and pays nothing
- [x] Cold chain: how warm goods may get, readings from the driver or a sensor, a warning at once and the list on the job; special handling shown to the driver
- [x] Customer chooses a new time or safe place
- [x] Pickup and delivery in one route, with the load on board worked out stop by stop. What goes from one customer to another passes the depot
- [x] Damage and loss claims, with the decision mailed to the customer. It books nothing in the accounts
- [x] Vehicle check before departure
- [x] Delivery promise based on real capacity: the hours of the drivers, how long a stop took before, what the vehicles carry and the room in the area. The online store can name the first day

## How hubs and merchants work

- Give each **area** the hub that delivers there. At "Scan at a hub", every scan says in large letters where the parcel goes next and puts it in the open bag for that hub. A hub can have ways that go through another hub.
- Close the bags, make a **trip between hubs** and let it leave: all closed bags for that hub go along. At the other end scan each bag, then each parcel inside. "The rest is missing" marks what was not there; a later scan anywhere finds it again.
- A parcel that is moving, missing or in a bag cannot leave with a driver or courier.
- A **merchant** is a contact that sends parcels with you, with its own charges, a part of the cash you keep, and a part of the charge for parcels that come back. In the customer portal they add parcels one by one, or paste up to 500 rows from a spreadsheet, and see where each one is.
- A **payout** takes every parcel that ended and was not settled yet: the cash collected less your charges. It can start by itself every so many days, always as a draft. Below zero, the merchant owes you.
- Cash that is corrected after its parcel was paid out is not settled again by itself, and a payout does not wait until the driver has handed the cash in.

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
