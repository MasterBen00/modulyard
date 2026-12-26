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
