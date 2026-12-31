type Change = { title: string; text: string; href?: string };
export type Release = {
  version: string;
  /** The day it was published, as 2026-12-31. */
  date: string;
  summary: string;
  /** Ids of modules that came with it. */
  modules?: string[];
  added?: Change[];
  fixed?: string[];
  note?: string;
};

/** Newest first. `npm run check` fails when the version of the app has no entry here. */
export const releases: Release[] = [
  {
    version: '0.3.1',
    date: '2026-12-31',
    summary: 'Look around in Modulyard with one command, and a clearer first start.',
    added: [
      { title: 'Try it in one command', text: 'The complete app with sample companies, from ready images. Nothing to build.', href: '/#try-heading' },
      { title: 'Plain words when a start fails', text: 'It says when Docker is missing or not running, when a port is in use, and which part did not start.' },
      { title: 'New apps from the latest release', text: 'A new app no longer contains work that is not finished yet.' },
    ],
  },
  {
    version: '0.3.0',
    date: '2026-12-30',
    summary: 'Ten new modules with a kit each, and connections for card readers, couriers, banks, and eBay.',
    modules: ['fieldservice', 'construction', 'pharmacy', 'events', 'charity', 'garage', 'farm', 'law', 'laundry', 'storerooms'],
    added: [
      { title: 'Card readers', text: 'The till sends the amount to the reader, and the receipt waits until the card is paid.', href: '/docs/modules/point-of-sale/' },
      { title: 'Couriers', text: 'Compare live prices, buy the label, and follow the parcel.', href: '/docs/modules/delivery/' },
      { title: 'Banks', text: 'Bank lines come in each morning, ready to match with your books.', href: '/docs/modules/accounting/' },
      { title: 'eBay', text: 'Orders come into Sales, and your free stock goes back.', href: '/docs/modules/sales/' },
      { title: 'First steps', text: 'A list on the home page guides a new company.', href: '/docs/your-first-day/' },
      { title: 'Reports from a question', text: 'Ask the AI helper for a report, then keep it. It needs your own AI key.', href: '/docs/work-together/' },
      { title: 'Ready for more countries', text: 'Starting taxes and leave for India, the United Kingdom, the United States, and the European Union.', href: '/your-country/' },
      { title: 'Phone app', text: 'Now also for sales, customers, the help desk, and the new modules.', href: '/docs/run-locally/' },
      { title: 'Shorter forms', text: 'Long forms show the important fields first.' },
    ],
    fixed: [
      'Choosing a photo or file in a normal form no longer gives an error.',
      'The report about who owes you money is quick again with very many invoices.',
      'The till keeps an item that is scanned just after it opens.',
      'The first start has more time on a slow computer.',
    ],
    note: 'The connections were tested with practice services, not with live accounts. Try yours with test keys first.',
  },
  {
    version: '0.2.0',
    date: '2026-12-30',
    summary: 'Five new modules with a kit each, and an online store with a modern look that you can change yourself.',
    modules: ['restaurant', 'hotel', 'school', 'gym', 'repairs'],
    added: [
      { title: 'Online store', text: 'Six designs with a live preview, your own colours and letters, video, slides, and times to collect an order.', href: '/docs/online-store/' },
      { title: 'Payments and money', text: 'Customers pay online with your own payment account, and payslips can include pay per piece.' },
      { title: 'Connections', text: 'SAML sign-in, notices on the phone, Google and Microsoft calendars, text messages, and WhatsApp.', href: '/docs/modules/connections/' },
    ],
    fixed: ['An order keeps the price that the customer agreed to, also when an offer runs.', 'Search stays quick for words that are in very many records.'],
  },
];
