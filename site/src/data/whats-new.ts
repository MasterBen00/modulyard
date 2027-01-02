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
    version: '0.4.2',
    date: '2027-01-02',
    summary: 'Making and starting an app works on slow and broken internet lines.',
    fixed: [
      'Making a new app no longer gives up after 5 minutes on a slow line, and goes on where it was when the line breaks. Each release has a smaller file for it, 9.5 MB instead of 15.5.',
      'The first start tries again by itself when a download of Docker breaks off.',
      'Building the app tries again when its build tool, Maven, does not come at once.',
      'Modules from the gallery no longer stop after 30 seconds on a slow line.',
    ],
  },
  {
    version: '0.4.1',
    date: '2027-01-02',
    summary: 'Installing and restoring a server works in cases where it stopped before, and limits of a company are kept everywhere.',
    added: [
      { title: 'When the whole server is gone', text: 'The guide says what to do, step by step. GitHub practises it with each change of the server files: install, back up, lose everything, and bring it back.', href: '/docs/on-a-server/' },
    ],
    fixed: [
      'The first install on a small server that gets the app from your computer no longer stops because the database is not running yet.',
      'Restoring a backup on such a server no longer tries to build the app there.',
      'A backup that failed no longer leaves a half folder that looks like a good one.',
      'Modules that are turned off no longer show in the menu of an owner.',
      'A company on hold can no longer go on working in a copy that it made before.',
      'A change that is sent without values gets a clear message.',
    ],
  },
  {
    version: '0.4.0',
    date: '2027-01-02',
    summary: 'Connect your AI assistant, describe a module in words, share it in the gallery, and download the Android app.',
    added: [
      { title: 'Connect your own AI assistant', text: 'Ask it which invoices are late, or let it suggest a quote. It sees what you may see, and changes nothing before you accept it.', href: '/docs/work-together/#your-own-assistant' },
      { title: 'Build a module by describing it', text: 'Say in plain words what you need. You see the plan first, and the command writes the code.', href: '/docs/your-own-module/#or-describe-it' },
      { title: 'The module gallery', text: 'Twelve modules to start with, such as car parking, a library and a vet clinic. You can share your own.', href: '/gallery/' },
      { title: 'The Android app, ready to install', text: 'Every release now has it as modulyard.apk, signed, so you need not build it.', href: '/docs/around-the-app/#on-a-phone' },
      { title: 'A small server is enough', text: 'Measured with a company of about a million rows: 2 GB of memory for up to 20 people at work, 4 GB for 100 and 8 GB for 200.', href: '/docs/on-a-server/#which-server' },
      { title: 'A business year for each module', text: '34 tests live through a made-up year of buying, selling, returns and month ends, and compare the books and stock with what should come out.' },
    ],
    fixed: [
      'A customer return, and goods received from an order, are no longer refused when the cost of one piece has no end, such as 10 divided by 3.',
      'A double click on an action does it once, and wrong values get a clear message.',
      'Opening the app asks the database far less, and the morning summary reads a company once.',
      'A calendar whose address holds a day that does not exist opens on today.',
      'The same import file can be chosen again after a problem, and the ruler of a map fits on a phone.',
      'An app with only some modules keeps the tests that prove that companies cannot see each other.',
      'A module of your own can send a customer to the page where they pay, change or cancel a subscription.',
    ],
    note: 'The assistant was tried with the official client library, not yet with claude.ai or ChatGPT. The Android app was tried in an emulator, and the servers were measured on a copy held to their size, not on rented ones.',
  },
  {
    version: '0.3.5',
    date: '2027-01-02',
    summary: 'New videos with a voice, quick with a huge company, and a security review.',
    added: [
      { title: 'A video with a voice for every kit', text: 'Slower and clearer than before, with subtitles and the text below. The main one follows a sale from the quote to the payment.', href: '/#video' },
    ],
    fixed: [
      'The History tab of a record shows times, choices and numbers as the rest of the page does, and no longer as the database keeps them. This also counts for changes saved earlier.',
      'The first files of a new server are kept when several arrive at the same moment.',
      'When a whole company starts its day together, the first page no longer keeps people waiting. Tried with 200 people at once and about five million rows.',
      'The room board, the hotel prices and the dispatch board stay quick with thousands of rows.',
      'At the till, one item that is gone no longer spoils the prices of the whole basket.',
      'Security: pages may run no scripts but our own, the server images have newer system packages, and a test calls every address without rights.',
      'Buttons, stars and calendars say the right thing to screen readers, and text on blue is readable in dark mode.',
      'The tutorial in your app uses the Java package of your app, so its code can be copied as it is.',
    ],
  },
  {
    version: '0.3.4',
    date: '2027-01-01',
    summary: 'SSLCommerz payments, tried with their sandbox, and two problems fixed.',
    added: [
      { title: 'Try SSLCommerz with a test card', text: 'The guide names the card and what to choose on their page.', href: '/docs/money/' },
    ],
    fixed: [
      'With SSLCommerz, a customer who opened the payment page and turned back can pay again.',
      'A wrong store ID or password of SSLCommerz is named as such.',
    ],
    note: 'bKash, Nagad and Rocket were not part of that test, and no real money was moved.',
  },
  {
    version: '0.3.3',
    date: '2026-12-31',
    summary: 'Stripe payments, tried with a real test space, and two problems fixed.',
    added: [
      { title: 'Try Stripe on your own computer', text: 'The guide shows how, also without an account at Stripe.', href: '/docs/money/' },
      { title: 'A video of every kit', text: 'See a kit at work on its page before you install it.', href: '/kits/' },
    ],
    fixed: [
      'Stripe keys with fewer rights are accepted, also those of a test space without an account.',
      'Money given back at Stripe is noticed, also after you gave back a part in Modulyard.',
    ],
    note: 'Payouts, fees, disputes and card readers of Stripe were not part of that test.',
  },
  {
    version: '0.3.2',
    date: '2026-12-31',
    summary: 'Easier to move in, quick with millions of rows, and steady when the power fails.',
    added: [
      { title: 'Check an import first', text: 'See every problem before anything is saved, and download the rows to fix.', href: '/docs/around-the-app/' },
      { title: 'Move in with your books', text: 'Bring opening balances, unpaid invoices and bills, fixed assets, employees, and open deals.', href: '/docs/modules/accounting/' },
      { title: 'Quick with much data', text: 'With 4.2 million rows in one company, Home opens in one second instead of 26.' },
      { title: 'Steady on a bad day', text: 'A test stops the database, fills the disk, cuts the power, and restores a backup while people sell. No confirmed sale is lost.', href: '/docs/on-a-server/' },
      { title: 'A guide for each kit', text: 'Follow a working day in each of the 25 kits, with pictures.', href: '/docs/kits-and-modules/' },
      { title: 'Easier to read', text: 'Every screen was checked in light and dark, on a computer and a phone.' },
    ],
    fixed: [
      'Buttons follow your rights: nobody is offered a step that would be refused.',
      'Goods sold at a till leave the stock also when the server stops in the middle of the sale.',
      'A damaged backup changes nothing when you try to restore it.',
      'A full disk or a database that is away is explained in plain words.',
    ],
    note: 'Speed was measured on one computer with made-up data.',
  },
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
