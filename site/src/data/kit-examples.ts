type KitExample = {
  name: string;
  folder: string;
  audience: string;
  flow: string;
  firstTask: string;
};

const kitExamples: Record<string, KitExample> = {
  wholesale: {
    name: 'Wholesale Desk', folder: 'wholesale-desk', flow: 'Purchase → Receive → Sell → Invoice',
    audience: 'Distributors and importers selling to businesses',
    firstTask: 'Open Sales → Sales orders, inspect a finished sale, then look for its linked invoice and delivery.',
  },
  agency: {
    name: 'Studio Desk', folder: 'studio-desk', flow: 'Win a deal → Run a project → Bill time',
    audience: 'Design, software, and consulting teams',
    firstTask: 'Open a sample project, review its tasks and time entries, then check which work can be billed.',
  },
  retail: {
    name: 'Market Counter', folder: 'market-counter', flow: 'Sell at the till → Count stock → Reorder',
    audience: 'Shops, pharmacies, and food counters',
    firstTask: 'Open Point of sale and review the products at the till. Compare them with the stock list.',
  },
  'online-shop': {
    name: 'Online Store', folder: 'online-store', flow: 'Publish a product → Take an order → Deliver',
    audience: 'Brands selling through their own website',
    firstTask: 'Open the online store and find a sample product. Then open the sales workspace to see how orders are managed.',
  },
  salon: {
    name: 'Studio Bookings', folder: 'studio-bookings', flow: 'Set availability → Take a booking → Send a reminder',
    audience: 'Salons, studios, and appointment-based services',
    firstTask: 'Open Bookings, review the sample services and their availability, and follow a booking through the calendar.',
  },
  courier: {
    name: 'Courier Desk', folder: 'courier-desk', flow: 'Dispatch → Deliver → Reconcile cash',
    audience: 'Parcel and local delivery teams',
    firstTask: 'Open Delivery and look at a route. Check how stops, failed deliveries, and cash collected appear to the dispatcher.',
  },
  factory: {
    name: 'Factory Desk', folder: 'factory-desk', flow: 'Plan production → Make → Inspect',
    audience: 'Small manufacturers with materials and quality checks',
    firstTask: 'Open a production order and review its material list, work steps, and quality checks.',
  },
  rental: {
    name: 'Rental Desk', folder: 'rental-desk', flow: 'Reserve → Hand over → Return',
    audience: 'Businesses renting out equipment or other assets',
    firstTask: 'Open the rental workspace and check asset availability before opening a reservation and its return details.',
  },
  property: {
    name: 'Property Desk', folder: 'property-desk', flow: 'Set up units → Manage leases → Collect rent',
    audience: 'Teams managing properties, tenants, and rent',
    firstTask: 'Open Property, review a building and its units, then look at how a lease connects to rent and repairs.',
  },
  training: {
    name: 'Training Desk', folder: 'training-desk', flow: 'Publish a course → Enrol → Assess',
    audience: 'Training centres, course providers, and tutors',
    firstTask: 'Open Learning, choose a sample course, and review the steps from enrolment through assessment.',
  },
  restaurant: {
    name: 'Table Desk', folder: 'table-desk', flow: 'Reserve → Seat → Cook → Pay',
    audience: 'Restaurants, cafés, and caterers',
    firstTask: 'Open Tables today, look at who comes this evening, and add a reservation to see which table it gets.',
  },
  hotel: {
    name: 'Guest House', folder: 'guest-house', flow: 'Book → Check in → Stay → Check out',
    audience: 'Hotels, guest houses, and hostels',
    firstTask: 'Open Front desk, choose a guest who arrives today, and follow the stay from room to bill.',
  },
  school: {
    name: 'School Desk', folder: 'school-desk', flow: 'Apply → Learn → Report → Pay',
    audience: 'Schools, academies, and training centres',
    firstTask: 'Open School day, take the register of a class, then look at its marks and timetable.',
  },
  gym: {
    name: 'Gym Desk', folder: 'gym-desk', flow: 'Join → Train → Stay',
    audience: 'Gyms, studios, and sports clubs',
    firstTask: 'Open Front desk, check in a sample member, then look at their programme and progress.',
  },
  'repair-shop': {
    name: 'Repair Desk', folder: 'repair-desk', flow: 'Take in → Agree → Repair → Give back',
    audience: 'Repair shops for phones, computers, bicycles, and more',
    firstTask: 'Open Board, choose a repair, and follow it from the price the customer accepted to the invoice.',
  },
  'field-service': {
    name: 'Service Desk', folder: 'service-desk', flow: 'Ask → Plan → Visit → Invoice',
    audience: 'Heating, cooling, electrical, plumbing, and cleaning companies',
    firstTask: 'Open Planning board, plan a waiting visit, then open it as the technician would on a phone.',
  },
  'construction': {
    name: 'Building Company', folder: 'building-company', flow: 'Estimate → Build → Measure → Bill',
    audience: 'Builders, contractors, and renovation companies',
    firstTask: 'Open Building sites, choose the two houses, and look at the drawing with its defects and at Budget and cost.',
  },
  'pharmacy': {
    name: 'Corner Pharmacy', folder: 'corner-pharmacy', flow: 'Prescription → Check → Label → Hand out',
    audience: 'Pharmacies and dispensaries',
    firstTask: 'Open Counter, choose Nora Fields, and look at what the checks found.',
  },
  'events': {
    name: 'Old Mill Theatre', folder: 'old-mill-theatre', flow: 'Plan → Sell → Door → Result',
    audience: 'Theatres, conferences, clubs and organisers',
    firstTask: 'Open What is on, choose the River Lights concert, and open its page as a guest.',
  },
  'charity': {
    name: 'Riverside Food Bank', folder: 'riverside-food-bank', flow: 'Appeal → Gift → Fund → Help',
    audience: 'Charities, food banks, clubs and places of worship',
    firstTask: 'Open Charity today, choose the kitchen appeal, and open its page as a giver.',
  },
  'car-workshop': {
    name: 'Northgate Garage', folder: 'northgate-garage', flow: 'Booking → Lift → Check → Yes',
    audience: 'Garages, tyre shops, van and motorcycle workshops',
    firstTask: 'Open Workshop today, choose the check of the Golf, and open its page as the owner.',
  },
  'farm': {
    name: 'Willow Farm', folder: 'willow-farm', flow: 'Sow → Diary → Harvest → Page for buyers',
    audience: 'Fruit, vegetable and grain farms, greenhouses, dairy, eggs and livestock',
    firstTask: 'Open Farm today, write down the work that is due, and bring in a harvest.',
  },
  'law-office': {
    name: 'Hill Street Law', folder: 'hill-street-law', flow: 'Conflict check → Letter signed → Dates and time → Bill',
    audience: 'Law firms and solo lawyers, notaries, patent offices and legal clinics',
    firstTask: 'Open a matter with a conflict check, send the engagement letter, and add a hearing to the court week.',
  },
  'laundry': {
    name: 'Corner Laundry', folder: 'corner-laundry', flow: 'Order → Tags → Machine → Ready → Handed out',
    audience: 'Laundries, dry cleaners, ironing and alteration shops, and linen services for hotels',
    firstTask: 'Take an order with three pieces, print the tags, and bring them through the steps to the counter.',
  },
  'storage-rooms': {
    name: 'Safe Corner Storage', folder: 'safe-corner-storage', flow: 'Plan → Rent and sign → Door code → Monthly bill',
    audience: 'Self storage houses, container yards and companies that keep goods for others',
    firstTask: 'Draw a floor with rooms, rent one out with a deposit, and see the code that opens the door.',
  },
};

export function getKitExample(id: string) {
  const example = kitExamples[id];
  if (!example) throw new Error(`No starter example for kit ${id}`);
  return {
    ...example,
    generate: `npx create-modulyard@latest ${example.folder} --name "${example.name}" --kit ${id}`,
    start: `cd ${example.folder}\nnode dev.mjs full`,
    guide: `/how-it-works/?kit=${id}#generate`,
  };
}
