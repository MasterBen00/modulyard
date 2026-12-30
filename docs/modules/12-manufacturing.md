# 12 Manufacturing and quality

Plan production, follow the work and know the true cost.

**Used by:** planners, floor staff, quality staff. **Needs:** 01, 03.

## V1

- [x] Material lists with several levels, versions, dates and expected waste
- [x] Work centres, steps, set-up time and running time
- [x] Production orders from sales, stock level or manual entry
- [x] Material availability and reservation
- [x] Issue materials by hand or automatically
- [x] Work instructions, files and images
- [x] Floor screen: start, pause, finish, quantity, scrap and reason
- [x] Partial output and unfinished work
- [x] Batch and serial tracking from material to product
- [x] Quality checks on receipt, during work and at the end
- [x] Hold, rework, accept or scrap
- [x] Planned and actual cost of material, labour and overhead
- [x] Reports: progress, delay, output, scrap and cost difference

## Full

- [x] Dated material planning with purchases, transfers from other warehouses and visible quality holds
- [x] Schedule with limited capacity, maintenance windows, drag and drop, and what-if copies
- [x] By-products, joint products and taking products apart
- [x] Product variants with rule-based materials
- [x] Engineering changes with approval and effect list
- [x] Subcontracted steps
- [x] Machine time, downtime and effectiveness
- [x] Machine data: machines or a gateway send their state and counter
- [x] Measuring tools with calibration: a tool that is due or failed cannot decide about goods, and a report shows goods measured with a tool that was off
- [x] Sampling plans (AQL) and control charts with the usual range, values that stand out, and how well they fit the limits
- [x] Problem reports with cause and corrective action
- [x] Operator skills required for a step
- [x] Garment set: size and colour grid, cutting, bundles, line balance, piece pay and order forecast
- [x] Batch recipes for food and chemicals
- [x] Delay forecast linked to customer orders

## How V1 works

**Start.** Make a work centre with what an hour of labour and of the machine costs. Then make a material list: the product, the materials for a round number of products, expected waste, and the steps. "Take into use" fixes the list; a later change is a new version, and orders that are already released keep the old one. Without steps, an order is reported in one go.

**Planning.** "What to make" compares stock with customer orders and with the lowest amounts under Reorder rules, and plans the orders you tick. Items with a material list are left out of the purchasing advice.

**Materials.** Releasing an order keeps the materials for it as far as there is stock. When goods arrive later, waiting orders get theirs, urgent and earliest first. Materials leave the stock by themselves as pieces are reported, or by hand when the list says so. People can take more, or something else, and put back what was not used.

**The floor.** People choose a work centre, press Start, Pause and Report. One person times one job at a time; starting another pauses the first. A step can only pass on what the step before it finished. When nobody pressed Start, the planned minutes count, unless you turn that off.

**Quality.** A quality plan asks its questions when goods arrive, after a step or at the end. Goods that wait stand in the hold place of the warehouse: they are counted and have value, but cannot be sold or used. The decision splits them into accept, rework, throw away and, for goods a supplier brought, back to the supplier. Those leave at once, and the purchase order they came on starts the credit note. Rework makes its own order.

**Cost.** Materials are taken at their stock cost, time at the rate of the work centre, and overhead as a percentage of both kinds of work. All of it goes to the account for unfinished work. Output leaves that account at the planned cost first, and "Finish order" corrects it to the real cost, also for what was sold in between. What goes wrong is booked as scrap. The cost panel opens to every material and minute.

**More or fewer after all.** "Change quantity" on a released order changes how many to make, also while people work on it. Materials, planned time and planned cost change along, and what the order needs no more goes to the orders that wait. It cannot be fewer than the pieces that were begun, cut into bundles or sent to another company, nor more than one batch holds. A repair order keeps its number of pieces.

### Recover missing materials

Open **Material planning** and select the warehouse that will make the goods. The plan shows purchase suggestions and offers transfer drafts from warehouses with eligible surplus. Source reservations, open local requirements, queued outbound transfers and reorder minimums reduce the suggested quantity. A draft stays linked to the plan and does not reserve physical stock.

The Store keeper sends the transfer and can update its expected arrival while it is on the way. The schedule uses the dated supply after dispatch. Arrival makes the goods available to waiting production orders. The material plan and production order show quality holds, expired stock and open supply separately.

## Must always be true

- A material list never contains itself at any level.
- Finished output cannot use the same material unit twice.
- A released order keeps its own version of materials and steps.
- Items on quality hold cannot be sold or used.
- Cost put into production equals finished, unfinished and scrap cost.

## Explain it

Unit cost opens to each material batch, work hour, machine hour and overhead rule.

## Main records

Material list, List version, Work centre, Step, Production order, Work order, Material issue, Output, Quality check, Problem report, Cost sheet.

### How outside work goes

Some steps are done by another company, such as painting or galvanising. On the material list, choose it under "Done by another company" and enter its price for one piece. A product that is made completely elsewhere has a list with just that one step.

1. When the pieces are ready for that step, open the production order and press **Send to …**. The materials of the step are taken from stock and go along. The new record can be printed as the paper for the driver.
2. The pieces and materials stay yours, and stay in the value of unfinished work.
3. **Write down what came back**: how many are good, and how many are lost or bad. A part is fine. The next step can go on with the good ones. The price is asked again here, for when the supplier wants another one.
4. **Enter the bill** makes a draft bill for the good ones. Until it is posted, the amount waits on the account "Outside work, not billed yet".

An order cannot be finished while pieces are still away. Alerts tell when something should be back. The report **Outside work** shows for each company how much was lost and how late it was.

Good to know: lost pieces are not charged to the supplier by themselves. If the posted bill differs from the price written down, book the difference on that account by hand. Material that the supplier sends back unused is put back with "Put back" on the production order.

### How the schedule goes

**Manufacturing → Schedule** puts all open production orders in one line and gives each step the hours that its work centre still has. The hours a day are set on the work centre and the free days in the production settings. A maintenance window takes away the specified hours on each covered day. Leave the hours empty to close that work centre for the whole day.

- Drag an order, or use its arrows, to give it the hours first. Change the hours of a work centre to see what overtime does. Try an order that does not exist yet. All of this only shows what would happen.
- **Use this line** keeps the new line for everybody. **Keep a copy** saves a try under a name, to compare or to come back to.
- An order waits for usable stock, expected receipts, dispatched transfers or other production orders. The schedule leaves the completion date open when there is no usable supply for a required material.
- Choose **Use forecast start** to save a date from the current schedule on an order that has yet to start. The floor displays this scheduled date alongside the original due date.
- For outside work, enter "Days it takes there" on the material list. When pieces are sent, the day they should be back counts.
- **Customer orders** shows which open deliveries will be late and by how many days. The same list is in the alerts.

The whole order finishes a step before the next step starts. Set weekly days off in production settings and enter machine closures as maintenance windows. The schedule uses work-centre hours and looks a little over a year ahead, for up to 500 open orders.

### How material lists for variants go

A shirt in three sizes and four colours needs only one list, made on the shirt itself:

- **Only for variants** on a material or a step: `XL`, or `XL` and `Blue`. Choices of the same option mean "one of these", choices of different options mean "both". When a word is a choice of two options, write the option too: `Colour: Blue`.
- **Same variant of it** on a material that has variants itself: the red shirt takes the red cloth. The option names must be the same on both items.

When the list is taken into use, each variant gets its own list from it, with only what counts for it. Orders, costs and planning use those. A new version replaces them all. For variants that you add later, press **Make lists for new variants**. A variant whose list somebody wrote by hand keeps that one.

### How batch recipes go

A recipe is a material list. "These materials make" says how much really comes out, after what cooks off.

- **Smallest batch** and **Largest batch** say what the kettle or oven takes. One production order is one batch. "What to make" and Material planning cut larger amounts into batches of about the same size.
- **Keeps for, in days** sets the best-before day of what is made, unless the order names another one. It needs an item that is tracked in batches.
- Temperatures, times and other values of each batch go into a quality plan after a step. Its answers stay with the order.

**The label.** Write **Ingredient facts** for each ingredient: its name on the label, the grams in one unit, allergens and what is in 100 g. Mark bags and boxes as packaging. Write facts for the product too, as its own weight is needed. The material list then shows:

- the ingredients in the order of their weight, with the share of each. What is made here is looked into, down to the last level;
- all allergens;
- energy and nutrition for 100 g of the product.

The order of ingredients and the energy factors follow Regulation (EU) No 1169/2011, Articles 18 and 31 and Annexes XIV and XV (text of 1 April 2025).

Good to know: this is a draft for the person who is responsible for the label, not a finished label. Polyols and organic acids are not counted apart, and laws in your country may ask for more, such as bold allergens, percentages or other allergens. For chemicals it only lists the hazard codes of what goes in. The class of a mixture depends on how much of each is in it, and an expert has to decide it.

### How the garment set goes

**Sizes and colours** shows one product in all its variants. Enter how many of each, or one number for all and press **Split like last year's sales**. It plans a production order for each variant. The same page says:

- how to cut: which sizes to put next to each other and how many layers to cut at once, so that no piece is too many. It is a good plan, not proven to be the best;
- how to spread the people over the steps, how much the line makes in an hour, and which step holds it up. It counts running minutes only.

**Bundles.** On a released order press **Make bundles**, print the tickets, and tie one to each bundle. After each step somebody scans the ticket, enters what went wrong and presses Done. The app counts the pieces for the order, and nobody can report the same step of a bundle twice.

**Piece pay.** Enter "Pay for each good piece" on a step of the material list. That pay is then the labour cost of the step, also when pieces are reported without a bundle. Minutes on the clock cost nothing on top. The report **Piece pay** says what each person earned with bundles, and people see their own sum on the Bundles page.

**On the payslip.** With the payroll module, set **Pay for pieces made from** in the payroll settings. Each month or week run then adds what a person earned with bundles since that day and was not paid yet. Work reported late is paid in the next run, and nothing is paid twice. The person needs an employee record with their login. Leave the day empty to enter piece pay by hand.

Good to know: only bundles count here, not pieces reported without a ticket. Laws on minimum wages and overtime count for piece pay too, and the app does not check them.

**Machines that speak for themselves.** Make an API key under Settings, API keys, with a role that may add machine stops. A machine, or a small gateway beside it, then sends `POST /api/m/manufacturing/machines/{number of the work centre}/signals` with `{"signals": [{"state": "RUNNING", "counter": 1200}]}`. The number is in the address of the work centre's page.

- `state` is `RUNNING` or `STOPPED`. A stop opens by itself and ends by itself. With `why` you can send one of `BROKEN`, `SETUP`, `MATERIAL`, `PEOPLE`, `POWER`, `CARE`, or the words of the machine.
- `counter` is all pieces since the counter began. When it drops, the app takes it that it began again at 0.
- `at` is when it happened. Without a connection, keep the signals and send up to 500 at once later. What was sent twice is left out.

Counted pieces are shown at the step on the floor and on the page Machines. They are not booked, as a machine does not know which pieces are good. Machines that speak OPC UA, Modbus or MQTT need a gateway that turns this into web requests, such as Node-RED. We have not tried it with a real machine.
