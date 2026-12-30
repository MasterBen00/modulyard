export const kitFinderGroups = [
  {
    id: 'goods',
    title: 'Buy, sell, or make products',
    description: 'Distribution, shops, ecommerce, and production',
    icon: 'Package',
    question: 'Which product workflow fits you best?',
    kits: [
      { id: 'wholesale', label: 'We supply other businesses' },
      { id: 'retail', label: 'We sell at a shop or counter' },
      { id: 'online-shop', label: 'Customers order from our website' },
      { id: 'factory', label: 'We make the products we sell' },
    ],
  },
  {
    id: 'services',
    title: 'Provide a service or teach',
    description: 'Client projects, appointments, and courses',
    icon: 'BriefcaseBusiness',
    question: 'How do customers work with you?',
    kits: [
      { id: 'agency', label: 'They hire us for projects' },
      { id: 'salon', label: 'They book appointments with us' },
      { id: 'training', label: 'They enrol in our classes or courses' },
      { id: 'school', label: 'Their children go to our school' },
      { id: 'gym', label: 'They are members and train with us' },
      { id: 'repair-shop', label: 'They bring things for us to repair' },
      { id: 'field-service', label: 'We go to them, to install, repair, or clean' },
      { id: 'construction', label: 'We build or renovate for them' },
      { id: 'pharmacy', label: 'We hand out medicines' },
      { id: 'events', label: 'We sell tickets for events' },
      { id: 'charity', label: 'We collect gifts and help people' },
      { id: 'car-workshop', label: 'We repair cars' },
      { id: 'farm', label: 'We grow food or keep animals' },
      { id: 'law-office', label: 'We are a law office' },
      { id: 'laundry', label: 'We run a laundry or dry cleaner' },
      { id: 'storage-rooms', label: 'We rent out storage rooms' },
    ],
  },
  {
    id: 'guests',
    title: 'Look after guests',
    description: 'Restaurants, hotels, and guest houses',
    icon: 'Hotel',
    question: 'What do your guests come for?',
    kits: [
      { id: 'restaurant', label: 'They eat with us, or we cater for them' },
      { id: 'hotel', label: 'They stay for the night' },
    ],
  },
  {
    id: 'operations',
    title: 'Run deliveries, rentals, or properties',
    description: 'Drivers, rentable assets, and leases',
    icon: 'Truck',
    question: 'What does your team manage?',
    kits: [
      { id: 'courier', label: 'Drivers, parcels, and delivery routes' },
      { id: 'rental', label: 'Equipment or other items customers rent' },
      { id: 'property', label: 'Properties, tenants, and leases' },
    ],
  },
] as const;

type FinderKit = (typeof kitFinderGroups)[number]['kits'][number]['id'];
type FocusOption = { label: string; reason: string; firstTask?: string; example?: { href: string; label: string } };
type FinderProfile = {
  focuses: readonly [FocusOption, FocusOption];
  demo?: { href: string; label: string };
};

export const kitFinderProfiles: Record<FinderKit, FinderProfile> = {
  wholesale: {
    focuses: [
      { label: 'Quote, ship, and invoice customer orders', reason: 'Sales, Inventory, and Accounting let you follow a business order from quote through shipment and payment.' },
      { label: 'Buy from suppliers and receive stock', reason: 'Purchasing and Inventory let you record what arrives against a supplier order and check it before paying the bill.', firstTask: 'Open a sample purchase order and compare the quantities ordered with the quantities received.', example: { href: '/workflows/#partial-receipt', label: 'See how to receive supplier stock' } },
    ],
    demo: { href: '/demo/#order-to-payment', label: 'Watch the Wholesale walkthrough' },
  },
  retail: {
    focuses: [
      { label: 'Ring up sales and returns at the till', reason: 'Point of sale gives counter staff a place to handle checkout and returns, including when the connection drops.', example: { href: '/how-it-works/retail/', label: 'See the Retail practice guide' } },
      { label: 'Count stock and reorder from suppliers', reason: 'Inventory and Purchasing give shop staff tools to count what is on hand and order replacement stock.', firstTask: 'Open Stock → Stock counts and review which items and locations a count covers.', example: { href: '/workflows/#stock-count', label: 'See how to count stock' } },
    ],
  },
  'online-shop': {
    focuses: [
      { label: 'Publish products and take orders online', reason: 'Website & online store gives customers a catalogue and checkout, and Sales gives your team a place to manage orders.' },
      { label: 'Get online orders out to customers', reason: 'Inventory and Delivery cover stock and dispatch alongside the online storefront.' },
    ],
  },
  factory: {
    focuses: [
      { label: 'Plan production and track materials', reason: 'Manufacturing & quality and Inventory connect production work with the materials it uses.' },
      { label: 'Check quality and maintain equipment', reason: 'The kit pairs Manufacturing & quality with Assets & maintenance for inspections and equipment service.' },
    ],
  },
  agency: {
    focuses: [
      { label: 'Plan projects and assign work', reason: 'CRM and Projects & timesheets let you track client deals and then plan and assign the work.' },
      { label: 'Track billable time and invoice clients', reason: 'Projects & timesheets and Accounting give you a path from approved time to billing.' },
    ],
    demo: { href: '/demo/#agency-workflow', label: 'Watch the Agency walkthrough' },
  },
  salon: {
    focuses: [
      { label: 'Let clients book available times', reason: 'Bookings lets you publish availability and give clients a way to reserve a time.' },
      { label: 'Manage appointments and reminders', reason: 'Bookings gives front-desk staff a place to manage schedules, reminders, and appointment changes.' },
    ],
  },
  training: {
    focuses: [
      { label: 'Publish courses and take enrolments', reason: 'Website & online store, Bookings, and Learning cover publishing course information and getting learners into sessions.' },
      { label: 'Assess learners and issue certificates', reason: 'Learning gives trainers tools for assessments, progress, and certificates.' },
    ],
  },
  restaurant: {
    focuses: [
      { label: 'Take reservations and seat guests', reason: 'Restaurant finds the best free table, keeps a waiting list, and lets guests reserve online.' },
      { label: 'Run the kitchen and parties', reason: 'Restaurant covers the kitchen list, allergens, waste, and catering quotes, next to the till and stock.' },
    ],
  },
  hotel: {
    focuses: [
      { label: 'Run the front desk and rooms', reason: 'Hotel shows arrivals, departures, and free rooms, and keeps one bill for each stay.' },
      { label: 'Set prices and take bookings online', reason: 'Hotel has price plans, seasons, a booking page, and check-in from home.' },
    ],
  },
  school: {
    focuses: [
      { label: 'Plan lessons, marks, and attendance', reason: 'School gives teachers a timetable, a quick register, marks, homework, and report cards.' },
      { label: 'Charge fees and keep families informed', reason: 'School puts fees on one bill for each student and gives every family its own page.' },
    ],
  },
  gym: {
    focuses: [
      { label: 'Check members in at the desk', reason: 'Gym shows at once whether a membership is valid and who is training now.' },
      { label: 'Train members and keep them', reason: 'Gym has programmes, workouts, and progress, and lists members who may be about to leave.' },
    ],
  },
  'repair-shop': {
    focuses: [
      { label: 'Take things in and agree on a price', reason: 'Repair shop records what came in and lets customers accept the price on their phone.' },
      { label: 'Organize the workshop and parts', reason: 'Repair shop has a board, a clock, and tests, and takes parts from Inventory.' },
    ],
  },
  'field-service': {
    focuses: [
      { label: 'Plan who goes where', reason: 'Field service has a board and a map, and finds free times that fit skills and distance.' },
      { label: 'Finish visits on the phone and invoice them', reason: 'Field service gives technicians a checklist, parts, photos, and a signature, and puts the work on a bill.' },
    ],
  },
  'construction': {
    focuses: [
      { label: 'Price work and win it', reason: 'Construction builds a price from your price book and lets the client accept it on their phone.' },
      { label: 'Run the site and watch the cost', reason: 'Construction has day sheets, drawings, defects, and inspections, and shows where the cost of each project will end.' },
    ],
  },
  'pharmacy': {
    focuses: [
      { label: 'Prescriptions with checks and labels', reason: 'Pharmacy compares each prescription with your own list and prints the labels.' },
      { label: 'Controlled medicines, insurers and fridges', reason: 'Pharmacy keeps the book of controlled medicines, claims, and temperatures next to your stock and till.' },
    ],
  },
  'events': {
    focuses: [
      { label: 'Seats, tickets and a door', reason: 'Events and tickets draws the hall, sells each seat once, and scans at the door.' },
      { label: 'Conferences with questions and badges', reason: 'Events and tickets asks each guest your questions and prints the badges.' },
    ],
  },
  'charity': {
    focuses: [
      { label: 'Appeals and regular gifts', reason: 'Charity gives each appeal a page, takes gifts by card or bank, and thanks the givers.' },
      { label: 'Help and volunteers', reason: 'Charity decides about requests with two people, and lets volunteers choose their times.' },
    ],
  },
  'car-workshop': {
    focuses: [
      { label: 'Lifts and online booking', reason: 'Car workshop plans each lift, and lets customers book only free time.' },
      { label: 'Checks with photos', reason: 'Car workshop shows owners what you found, and puts their yes into the repair.' },
    ],
  },
  'farm': {
    focuses: [
      { label: 'Fields and harvests', reason: 'Farm plans each field, keeps the diary, and shows what one kilo cost.' },
      { label: 'Animals', reason: 'Farm keeps a card for each animal, with medicines, births, milk and eggs.' },
    ],
  },
  'law-office': {
    focuses: [
      { label: 'Matters and court dates', reason: 'Law office checks for conflicts, counts deadlines and shows the court week.' },
      { label: 'Time, bills and client money', reason: 'Law office turns time into bills, and keeps client money apart from yours.' },
    ],
  },
  'laundry': {
    focuses: [
      { label: 'Counter and tags', reason: 'Laundry takes orders, prints a tag for each piece and shows where it is.' },
      { label: 'Rounds and hotel linen', reason: 'Laundry plans collection rounds, and counts and bills linen for hotels and restaurants.' },
    ],
  },
  'storage-rooms': {
    focuses: [
      { label: 'Rooms and contracts', reason: 'Storage shows the plan of the rooms, and lets people rent and sign online.' },
      { label: 'Goods kept for others', reason: 'Storage counts pallets and boxes, and sends them back or destroys them when asked.' },
    ],
  },
  courier: {
    focuses: [
      { label: 'Assign drivers and plan routes', reason: 'Delivery gives dispatchers tools to assign jobs and drivers a route they can use offline.' },
      { label: 'Capture proof of delivery and count cash', reason: 'Delivery can capture proof at the stop and reconcile the cash drivers hand over.' },
    ],
  },
  rental: {
    focuses: [
      { label: 'Check availability and reserve items', reason: 'Rental helps staff check availability before promising equipment or other items to a customer.' },
      { label: 'Manage handovers, extensions, and returns', reason: 'Rental tracks handovers and returns alongside changes to the rental period and related charges.' },
    ],
  },
  property: {
    focuses: [
      { label: 'Track leases, rent, and shared costs', reason: 'Property brings units, tenants, leases, rent, and cost allocation into the same workflow.' },
      { label: 'Manage tenant requests and repairs', reason: 'Property and Help desk give staff tools to connect repair requests and follow-up with the properties they manage.' },
    ],
  },
};
