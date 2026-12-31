import kitsData from './kits.json';

export const categories = [
  'Platform', 'Sales & service', 'Finance & people', 'Operations', 'Commerce & delivery', 'Kinds of business',
] as const;

type Category = (typeof categories)[number];

type Module = {
  id: string;
  title: string;
  category: Category;
  icon: string;
  description: string;
  features: string[];
};

function module(
  id: string, title: string, category: Category, icon: string,
  description: string, features: string[],
): Module {
  return { id, title, category, icon, description, features };
}

export const modules = [
  module('sales', 'Sales', 'Sales & service', 'ShoppingCart',
    'Turn quotes into orders, deliveries, and invoices.',
    ['Build quotes with options, compare revisions, and collect customer acceptance online.', 'Handle price lists, discount approvals, partial deliveries, and deposits.', 'Link returns, credits, and refunds to the original sale.', 'Run offers, coupons, bundles, and long-term customer contracts.', 'Give customers their own login for quotes, orders, invoices, and returns.', 'Plan sales rounds and take orders offline on the road.']),
  module('accounting', 'Accounting', 'Finance & people', 'Calculator',
    'Run invoices, bills, payments, and the general ledger.',
    ['Keep balanced journal entries and reverse posted mistakes with a linked entry.', 'Track what customers owe, pay suppliers, and reconcile bank statements.', 'Review trial balances, profit and loss, cash flow, and tax summaries.', 'Follow official VAT and tax rules for the countries included, with dated rates and return forms.', 'Handle budgets, loans, cheques, late fees, and several companies together.', 'Give an auditor read-only access and close each month from a checklist.']),
  module('inventory', 'Inventory', 'Operations', 'Package',
    'Know what is on hand, reserved, or on its way.',
    ['Organize warehouses, shelves, and bins with lot and serial tracking.', 'Receive, transfer, reserve, and deliver stock, including partial shipments.', 'Count stock and review its value, movement, and age.', 'Receive, pick, pack, and count with a phone and barcodes, also offline.', 'Plan reorders from sales history, season, and supplier lead time.', 'Trace a batch from supplier to customer and run a recall.']),
  module('crm', 'CRM', 'Sales & service', 'ContactRound',
    'Follow leads, manage deals, and see what is moving.',
    ['Manage leads and deals through stages and pipelines.', 'Capture leads from forms and use rules to assign them.', 'Track activities, conversion, and pipeline performance.', 'Connect each seller’s own mailbox, with private mail kept private.', 'Share a meeting link that shows when your team is free.', 'See customer health and lead scores with the reasons behind them.']),
  module('projects', 'Projects & timesheets', 'Sales & service', 'Kanban',
    'Plan projects, log time, and bill the work.',
    ['Manage tasks, dependencies, milestones, and project templates.', 'Record and approve billable and non-billable time.', 'Bill by time, fixed price, or milestone and see project costs.', 'Work with boards, timelines, sprints, and a team capacity plan.', 'Let clients follow chosen tasks, files, and approvals.', 'Enter time offline on a phone.']),
  module('manufacturing', 'Manufacturing & quality', 'Operations', 'Factory',
    'Plan production, track materials, and check quality.',
    ['Define material lists, work centres, and production steps.', 'Track materials, output, scrap, and actual costs from the shop floor.', 'Run checks on receipt, during work, and on finished goods.', 'Schedule with limited capacity and compare what-if plans.', 'Read machine states and counters, and calibrate measuring tools.', 'Use ready-made setups for garments and for food or chemical batches.']),
  module('platform', 'Platform core', 'Platform', 'Layers',
    'Manage companies, roles, approvals, and audit history.',
    ['Give each company its own data, settings, and user permissions.', 'Use shared forms, custom fields, files, comments, and change history.', 'Set up approval rules, automations, background jobs, and reminders.', 'Sign in with two-step login, passkeys, or company single sign-on.', 'Let customers and suppliers use a portal of their own.', 'Try changes in a what-if copy and see what can be undone.']),
  module('contacts-catalogue', 'Contacts & catalogue', 'Platform', 'BookOpen',
    'Keep customers, suppliers, items, and prices in one place.',
    ['Maintain shared customer and supplier records.', 'Organize items and services with categories, units, and variants.', 'Reuse catalogue information and prices across business modules.', 'Find duplicates and merge them without losing history.', 'Set prices by customer, quantity, currency, and date, or work them out from the cost.', 'Print labels and barcodes, and read a supplier’s price list from a file.']),
  module('purchasing', 'Purchasing', 'Operations', 'ClipboardList',
    'Buy from suppliers and check what you were billed.',
    ['Request and approve purchases, compare supplier quotes, and issue orders.', 'Match purchase orders, receipts, and bills.', 'Review supplier performance, deliveries, and spending.', 'Run tenders with sealed bids and a scored award.', 'Let suppliers confirm orders and enter prices in their own portal.', 'Get warnings about split orders, new suppliers, and sudden price rises.']),
  module('hr-payroll', 'HR & payroll', 'Finance & people', 'UsersRound',
    'Manage attendance, leave, employee records, and pay runs.',
    ['Keep employee records, shifts, attendance, and leave together.', 'Calculate pay from configured structures, time, allowances, and deductions.', 'Review pay runs and issue payslips, accounting entries, and payment files.', 'Let staff ask for leave, claim expenses, and swap shifts from a phone.', 'Hire with a jobs page, and run reviews, goals, and surveys.', 'Follow a checklist when somebody joins or leaves, up to the final pay.']),
  module('helpdesk', 'Help desk', 'Sales & service', 'Headset',
    'Manage requests with owners, deadlines, and conversations.',
    ['Bring requests into tickets and route them to a team.', 'Track deadlines, priorities, and responses.', 'Keep support work connected to customer and business records.', 'Add live chat to any website. Every chat is kept as a ticket.', 'Offer a help centre with articles and community questions.', 'Handle warranty and repair cases with parts and labour.']),
  module('bookings', 'Bookings', 'Sales & service', 'CalendarDays',
    'Take appointments and manage the availability behind them.',
    ['Show available times online and let customers reserve a slot.', 'Manage staff, resources, availability, and booking rules.', 'Send reminders and track changes, cancellations, and no-shows.', 'Sell packages and passes, and keep a waiting list.', 'Show a queue screen and let visitors check themselves in.', 'Put the booking page on any website.']),
  module('pos', 'Point of sale', 'Commerce & delivery', 'Store',
    'Sell at the counter, even when the connection drops.',
    ['Use touch, keyboard, and barcode checkout.', 'Handle cash shifts, split payments, returns, and exchanges.', 'Keep serving offline and sync sales when the connection returns.', 'Run a restaurant with a floor plan, kitchen screen, and recipes that use stock.', 'Offer self checkout and collection of online orders.', 'Set prices, screens, and rules for all shops from head office.']),
  module('assets', 'Assets & maintenance', 'Operations', 'Wrench',
    'Track equipment, service schedules, and repairs.',
    ['Keep a record of equipment and its history.', 'Schedule maintenance and follow repair work.', 'Review upcoming work, downtime, and parts requirements.', 'Look equipment up by QR label and audit it by scanning.', 'Look after vehicles, fuel, trips, and licences.', 'Finish repair work offline, with photos and parts.']),
  module('subscriptions', 'Subscriptions', 'Finance & people', 'Repeat2',
    'Manage plans, renewals, and recurring charges.',
    ['Set up plans and recurring invoice schedules.', 'Handle customer changes and collect overdue payments with reminders.', 'Follow renewals, departures, and recurring revenue.', 'Offer trials, add-ons, prepaid credits, and usage-based prices.', 'Change prices for many customers with a preview and notice.', 'Use membership cards that say which doors and services a plan includes.']),
  module('marketing', 'Marketing', 'Commerce & delivery', 'Megaphone',
    'Run campaigns and organize customer audiences.',
    ['Group audiences and manage contact permissions.', 'Create campaigns, email templates, and forms.', 'Track referrals and campaign performance.', 'Build journeys that wait, branch, and stop at a goal.', 'Test two versions and measure the real effect with a comparison group.', 'Run events with registration, tickets, and check-in.']),
  module('documents', 'Documents & signing', 'Platform', 'FilePenLine',
    'Organize business files and collect signatures.',
    ['Keep documents in folders and link them to business records.', 'Reuse templates, manage versions, and request reviews.', 'Share documents with people outside the app for a response or signature.', 'Keep a company wiki and policies that staff confirm they have read.', 'Black out parts of a page before sharing it.', 'Follow contract dates, renewals, and retention times.']),
  module('reports', 'Reports & dashboards', 'Platform', 'ChartNoAxesColumnIncreasing',
    'Build dashboards and trace figures back to records.',
    ['Use predefined dashboards or arrange your own widgets.', 'Build, filter, group, and share reports with drill-downs.', 'Export or schedule reports in supported formats.', 'Compare with last period, last year, or a target.', 'See forecasts as a range, and results on maps and wall screens.', 'Feed saved reports to other reporting tools.']),
  module('developer-kit', 'Developer kit', 'Platform', 'CodeXml',
    'Generate a separate app with the modules you chose.',
    ['Choose a kit, modules, branding, and country from the command line.', 'Scaffold a custom record with a table, API, permissions, and screens.', 'Extend the generated codebase using documented extension points.', 'Add or remove a module later, with a warning about its data.', 'Change colours and logo with the theme builder.', 'Move data over from other business software or spreadsheets.']),
  module('website', 'Website & online store', 'Commerce & delivery', 'Globe',
    'Publish pages and sell from an online catalogue.',
    ['Build and publish branded pages with reusable content blocks.', 'Offer product search, cart, checkout, and customer order tracking.', 'Connect promotions, delivery charges, and collection options to sales.', 'Run several websites from one company.', 'Open a marketplace with other sellers, commission, payouts, and disputes.', 'Sell gift cards, digital products, subscriptions, bookings, and rentals.']),
  module('delivery', 'Delivery', 'Commerce & delivery', 'Truck',
    'Dispatch drivers and capture proof of delivery.',
    ['Plan routes, assign jobs, and track delivery status.', 'Let drivers complete stops offline after loading the route.', 'Capture photos, signatures, or codes and reconcile cash handed over.', 'Plan again from the current position when an order or driver changes.', 'Let customers follow a delivery and choose a new time.', 'Work with merchants, bulk parcel uploads, hubs, and driver pay.']),
  module('connections', 'Connections', 'Platform', 'Plug',
    'Manage configured integrations and see when they fail.',
    ['Use one place to configure available connectors and test credentials.', 'Review call history with private details hidden.', 'Retry or replay failed messages and monitor connection status.', 'Send and receive files on a schedule, and trade order files with large buyers.', 'Use the ready packages for Zapier and n8n, or signed webhooks.', 'Build your own connector with the generator and test kit.']),
  module('rental', 'Rental', 'Kinds of business', 'KeyRound',
    'Reserve assets, hand them over, and process returns.',
    ['Check equipment availability before confirming a reservation.', 'Record handover, extensions, returns, and damage.', 'Bill for the rental period and applicable extra charges.', 'Take rentals online with live availability.', 'Charge by meter, distance, or fuel, and offer rent-to-own.', 'Compare photos from before and after a rental.']),
  module('property', 'Property', 'Kinds of business', 'Building',
    'Manage leases, rent, shared costs, and repairs.',
    ['Track buildings, units, tenants, and lease records.', 'Manage rent and allocate shared costs.', 'Link occupants and properties to repairs and service requests.', 'Give residents and owners a portal, and guards a gate screen.', 'Hold owners’ meetings with proposals, votes, and minutes.', 'Sell units with instalments, agents, and handover.']),
  module('chat', 'Team chat', 'Platform', 'MessagesSquare',
    'Keep conversations close to the work they’re about.',
    ['Talk in team conversations or alongside a business record.', 'Share updates and find earlier discussions.', 'Keep access to linked records governed by existing permissions.', 'Call each other by voice or video and share a screen, for up to six people.', 'Turn a message into a task or ticket, and approve requests from the chat.', 'Publish company news and urgent messages that need a confirmation.']),
  module('learning', 'Learning', 'Finance & people', 'GraduationCap',
    'Run training, assess learners, and issue certificates.',
    ['Organize courses, sessions, and materials.', 'Track progress and assess what learners completed.', 'Issue certificates and connect training to business workflows.', 'Set learning paths by job and enrol people automatically.', 'Import SCORM and xAPI courses, and read lessons offline.', 'Sell courses, bundles, and memberships.']),
  module('risk', 'Risk & compliance', 'Operations', 'ShieldCheck',
    'Track inspections, evidence, and corrective actions.',
    ['Plan inspections and capture evidence.', 'Assign corrective actions and record how issues are closed.', 'Link checks and follow-up to the teams or records involved.', 'Report incidents and near misses, and find their cause.', 'Keep a risk register, audits, emergency plans, and drills.', 'Offer a private reporting channel that can stay anonymous.']),
  module('restaurant', 'Restaurant', 'Kinds of business', 'UtensilsCrossed',
    'Seat guests, run the kitchen, and cater for parties.',
    ['Take reservations by phone and online, with the best free table chosen for you.', 'Keep a waiting list and see the whole evening on one page.', 'Record allergens and diets, and show guests a menu they can filter.', 'Plan the kitchen by day and track waste and food safety checks.', 'Quote parties and catering, take deposits, and invoice them.', 'See which dishes earn their place.']),
  module('hotel', 'Hotel', 'Kinds of business', 'BedDouble',
    'Manage rooms, reservations, prices, and guests.',
    ['See every room and day on one board without selling a night twice.', 'Check guests in and out with one bill for the stay.', 'Set price plans, seasons, and rules in a price calendar.', 'Take bookings on your own site and let guests check in from home.', 'Share out cleaning by phone and keep track of repairs.', 'Exchange room calendars with other booking sites.']),
  module('school', 'School', 'Kinds of business', 'School',
    'Run classes, marks, fees, and contact with families.',
    ['Take applications online and turn them into students.', 'Plan a timetable without clashes and cover for absent teachers.', 'Take attendance in seconds and tell families when a child is missing.', 'Enter marks in a grid and publish report cards.', 'Charge fees by plan, with less for brothers and sisters.', 'Give every family a page with homework, notices, and bills.']),
  module('gym', 'Gym', 'Kinds of business', 'Dumbbell',
    'Welcome members, plan training, and follow progress.',
    ['Check members in by card or name and see who may come in.', 'Give members training programmes and suggest weights for today.', 'Let members record workouts and progress on their own page.', 'Spot members who may leave before they do.', 'Rent lockers and run challenges.', 'Turn trial visits into memberships.']),
  module('repairs', 'Repair shop', 'Kinds of business', 'Hammer',
    'Take things in, agree on a price, and repair them.',
    ['Record what came in with photos, a signature, and a label.', 'Let customers accept the price and follow the repair on their phone.', 'Move work across a board and track time for each technician.', 'Take parts from stock and order what is missing.', 'Test before and after, and keep track of warranty.', 'Lend a replacement while the repair runs.']),
  module('fieldservice', 'Field service', 'Kinds of business', 'MapPinHouse',
    'Plan visits to customers and finish them on the phone.',
    ['Plan visits on a board and a map, with free times that fit skills and distance.', 'Give technicians their day, a checklist, and the way there on their phone.', 'Let customers accept the price, follow the visit, and pay online.', 'Take parts from the van and count the hours of work.', 'Run service plans that make their visits and charge by themselves.', 'Keep the equipment and the history of every place.']),
  module('construction', 'Construction', 'Kinds of business', 'HardHat',
    'Price building work, run the site, and know what it costs.',
    ['Build estimates from your own price book of labour, materials, and machines.', 'Let clients accept a price or a change on their phone, and start the project from it.', 'Write day sheets on the site and turn approved work into measurements and bills.', 'Mark defects on a drawing and send them to whoever repairs them.', 'Ask architects questions and keep every answer with the project.', 'Compare budget, cost so far, and expected profit for each part of the work.']),
  module('pharmacy', 'Pharmacy', 'Kinds of business', 'Pill',
    'Check, label, and hand out prescriptions, and keep the records behind them.',
    ['Compare each prescription with allergies, age, and other medicines that your pharmacist wrote down.', 'Print labels with the dose, and take batches that expire first.', 'Keep a book of controlled medicines that nobody can change afterwards.', 'Split the price between patient and insurer, and send claims.', 'Remind patients before a medicine is used up, and let them ask for more.', 'Stop the till and the online store from selling what needs a prescription.']),
  module('events', 'Events and tickets', 'Kinds of business', 'Ticket',
    'Plan events, sell tickets with or without seats, and let guests in.',
    ['Draw the rows of your hall, and let guests choose their seats.', 'Sell on your own page, at the counter and on the phone from the same places.', 'Give discount codes, and offer free places to the waiting list by itself.', 'Scan tickets at the door, also when the connection is gone.', 'Tell all guests when the time changes, and give card payments back.', 'See what each event brought after its costs.']),
  module('charity', 'Charity', 'Kinds of business', 'HeartHandshake',
    'Collect gifts, keep each fund for its purpose, help people and plan volunteers.',
    ['Open a page for each appeal, with a goal, news and amounts that say what they buy.', 'Take gifts once or regularly, by card or by bank, with a receipt and a thank you.', 'Count money for one purpose apart, and never pay out more than is in it.', 'Give each giver a page with a statement of the year.', 'Decide about requests for help with two people.', 'Let volunteers choose when they come, and count their hours.']),
  module('garage', 'Car workshop', 'Kinds of business', 'Car',
    'Plan your lifts, check cars with photos, and keep tyres and courtesy cars in order.',
    ['Give each car a lift and an hour, never two at once.', 'Let customers book online, only when a lift is free for long enough.', 'Check a car on a phone with photos, and let the owner say yes, later or no.', 'Keep what was put off, and ask again at the right time.', 'Know where each set of tyres stands, and when an inspection is due.', 'Lend courtesy cars with a signed agreement, and charge what is missing.']),
  module('farm', 'Farm', 'Kinds of business', 'Tractor',
    'Plan your fields, keep a work diary, and follow each harvest and each animal.',
    ['See each field through the year, and what is free.', 'Let a crop bring its own tasks, with seed and sprays from the stock.', 'Know when you may harvest, go into the field, or use the milk again.', 'Bring a harvest into the stock as a batch, with what it cost.', 'Show buyers where it grew, with a code on the box.', 'Keep a card for each animal: family, weight, medicines and births.']),
  module('law', 'Law office', 'Kinds of business', 'Scale',
    'Open matters after a conflict check, never miss a court date, and keep client money apart.',
    ['Check each new client against everybody the office ever met.', 'Keep a confidential matter for its own team, also in search and reports.', 'Count deadlines in working days, and let a second person confirm the critical ones.', 'Record time with a timer, and turn it into one bill.', 'Hold client money apart, with two people for every payment.', 'Let clients sign, read shared papers and send files on their own page.']),
  module('laundry', 'Laundry', 'Kinds of business', 'WashingMachine',
    'Tag every piece, know where it hangs, and hand it out only when it is ready and paid.',
    ['Take an order in seconds, priced per piece or per kilo.', 'Print a numbered tag for every piece and follow it by scanning.', 'Fill machines by program, and stop a piece that cannot take the heat.', 'Promise only days that still have room.', 'Sell prepaid packages, and handle claims with a decision on record.', 'Collect and deliver in rounds, and count linen for hotels every month.']),
  module('storerooms', 'Storage for others', 'Kinds of business', 'Warehouse',
    'Rent out rooms by the month, let people in with their own code, and bill them all at once.',
    ['See on a plan which rooms are free, rented or late with paying.', 'Let people rent, sign and pay on your website in one go.', 'Give each person a code for the door, and block it when a bill stays open.', 'Bill every contract of the month with one button.', 'Hold deposits apart and use them only for what is owed.', 'Keep pallets and boxes for others, with labels and orders to send them back.']),
];

export const kits = kitsData;

export const moduleAliases: Readonly<Record<string, string>> = {
  contacts: 'contacts-catalogue',
  catalogue: 'contacts-catalogue',
  hr: 'hr-payroll',
  payroll: 'hr-payroll',
};

export function getModule(id: string) {
  const slug = moduleAliases[id] ?? id;
  return modules.find((item) => item.id === slug);
}

export function getKitModules(ids: string[]) {
  const unique = new Set(ids.map((id) => moduleAliases[id] ?? id));
  return modules.filter((item) => unique.has(item.id));
}
