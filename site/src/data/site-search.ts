import { kits, modules } from './catalog';
import { docs } from './docs';
import { gallery } from './gallery';
import { installFaq } from './install-faq';
import { getKitExample } from './kit-examples';
import { kitSetupPaths, kitSetupHref, type GuidedKit } from './kit-setup-paths';
import { releases } from './whats-new';
import { workflows } from './workflows';

type SearchEntry = {
  title: string;
  summary: string;
  kind: 'Documentation' | 'Guide' | 'Demo' | 'Workflow' | 'Module' | 'Starter kit';
  href: string;
  keywords: string;
};

export const searchKinds = ['Documentation', 'Guide', 'Demo', 'Workflow', 'Module', 'Starter kit'] as const;

export const siteSearch: SearchEntry[] = [
  { title: 'Get help', summary: 'Have Modulyard set up, hosted, or changed for your business.', kind: 'Guide', href: '/get-help/', keywords: 'help support contact email hire setup hosting training custom work price paid service' },
  { title: "What's new", summary: 'What each version of Modulyard added and fixed.', kind: 'Guide', href: '/whats-new/', keywords: `release notes changelog version update history ${releases.map(({ version }) => version).join(' ')}` },
  { title: 'Module gallery', summary: 'Modules that people share, and how to put one in your app or share your own.', kind: 'Guide', href: '/gallery/', keywords: `gallery share community directory plans ${gallery.plans.map(({ title, about }) => `${title} ${about}`).join(' ')} ${gallery.modules.map(({ title }: { title: string }) => title).join(' ')}` },
  { title: 'Ready for your country', summary: 'The accounts, tax rates, and leave rules that a new company can start with.', kind: 'Guide', href: '/your-country/', keywords: 'country pack tax vat gst tds cis sales tax leave holiday law india united kingdom uk united states usa european union eu europe bangladesh localisation' },
  { title: 'Try Modulyard with one command', summary: 'Start the complete app with sample companies from ready images. It needs only Docker.', kind: 'Guide', href: '/#try-heading', keywords: 'try demo docker compose image look around test trial quick start' },
  { title: 'Count stock in a warehouse', summary: 'Follow the stock count workflow and review differences before posting a correction.', kind: 'Workflow', href: '/workflows/#stock-count', keywords: 'count stock inventory audit cycle count warehouse shelves stock take stocktake stocktaking' },
  { title: 'Send a quote to a customer', summary: 'See what a customer quote contains and how it becomes a sales order once accepted.', kind: 'Demo', href: '/demo/#wholesale-quote', keywords: 'send quote sales quotation estimate price proposals' },
  { title: 'Prepare to import customers', summary: 'See which customer fields to collect and what to verify before bringing customer records across.', kind: 'Guide', href: '/how-it-works/migration/#customers', keywords: 'import customers migrate customer contacts csv spreadsheet excel upload old system' },
  { title: 'Wholesale sandbox', summary: 'Create a sample quote, confirm the order, ship stock, and record a payment in your browser.', kind: 'Demo', href: '/demo/wholesale-sandbox/', keywords: 'simulation interactive test trial sample customer quote payment workflow' },
  { title: 'Retail checkout sandbox', summary: 'Open a till, take a sample cash payment, and check the receipt, stock, and drawer.', kind: 'Demo', href: '/demo/retail-sandbox/', keywords: 'simulation interactive retail pos point of sale cash register payment cashier checkout change' },
  { title: 'Agency billing sandbox', summary: 'Log client project hours, approve the entry, and create a draft invoice.', kind: 'Demo', href: '/demo/agency-sandbox/', keywords: 'client billing time timesheets billable approval invoice agency simulation' },
  { title: 'Windows setup troubleshooting', summary: 'Check Docker, ports, browser connectivity, IntelliJ, and Java or Maven errors.', kind: 'Guide', href: '/how-it-works/windows/', keywords: 'jdk windows powershell docker node localhost stuck launch error port' },
  { title: 'Sample data pack', summary: 'Download practice contacts, products, supplier prices, and expected results.', kind: 'Guide', href: '/how-it-works/sample-data/', keywords: 'csv templates sample company import practice customers stock worksheet' },
  { title: 'Mixed business scenarios', summary: 'See how to choose a starting kit when a company uses more than one workflow.', kind: 'Starter kit', href: '/kits/scenarios/', keywords: 'wholesale trade counter retail ecommerce agency appointments multiple modules combination' },
  { title: 'Saved kits', summary: 'Keep setup plans and workflows you want to try in this browser.', kind: 'Starter kit', href: '/kits/shortlist/', keywords: 'save favorites evaluation shortlist configurations compare shortlist' },
  ...kits.filter(({ id }) => Object.hasOwn(kitSetupPaths, id)).map(({ id, title }) => ({
    title: id === 'online-shop' ? 'Online Shop first-run guide' : `${title} setup path`,
    summary: `Generate the kit, start the sample company, and ${kitSetupPaths[id as GuidedKit].practiceLabel.toLowerCase()}.`,
    kind: 'Guide' as const, href: kitSetupHref(id), keywords: `first run install start setup ${getKitExample(id).flow}`,
  })),
  { title: 'Agency walkthrough', summary: 'Follow a client project from a deal to its draft invoice.', kind: 'Demo', href: '/demo/#agency-workflow', keywords: 'demo projects billable time invoice screenshot' },
  { title: 'Find a starter kit', summary: 'Answer three questions and get a kit recommendation.', kind: 'Starter kit', href: '/kits/find/', keywords: 'quiz choose recommend business fit' },
  { title: 'Compare starter kits', summary: 'Choose two or three kits and compare the workflows, modules, and roles.', kind: 'Starter kit', href: '/kits/compare/', keywords: 'compare side by side wholesale retail shop online shop choice' },
  { title: 'Customize your starter kit', summary: 'Choose modules, copy the setup command, and print your setup plan.', kind: 'Starter kit', href: '/kits/build/', keywords: 'kit builder share configuration printable export pdf command generator' },
  { title: 'Start and sign in to a sample app', summary: 'Run the generated app and find the credentials for the sample company.', kind: 'Guide', href: '/how-it-works/#start', keywords: 'docker localhost 8088 password login sign in sample records' },
  { title: 'Set up users and roles', summary: 'Map staff to roles, invite people, and verify which actions they can perform.', kind: 'Guide', href: '/how-it-works/go-live/#access', keywords: 'user roles permissions security access invite onboarding member' },
  { title: 'First Wholesale sale checklist', summary: 'Try your first sale with sample data in a running Wholesale app.', kind: 'Guide', href: '/how-it-works/?kit=wholesale#wholesale-first-run', keywords: 'first run install practice wholesale invoice shipment order payment' },
  { title: 'Retail first-run checklist', summary: 'Start the Retail kit and practise ringing up a sale at the till.', kind: 'Guide', href: '/how-it-works/retail/#retail-first-run', keywords: 'retail install setup check cashier pos register till' },
  ...installFaq.map(({ id, question, answer, keywords }) => ({ title: question, summary: `${answer.split('. ')[0].replace(/\.$/, '')}.`, kind: 'Guide' as const, href: `/how-it-works/faq/#${id}`, keywords })),
  ...docs.map(({ title, summary, href, headings, module }) => ({ title: module ? `${title}: all functions` : title, summary, kind: 'Documentation' as const, href, keywords: `docs manual ${headings.map(({ text }) => text).join(' ')}` })),
  ...workflows.filter(({ id }) => id !== 'stock-count').map(({ id, title, summary, keywords }) => ({ title, summary, kind: 'Workflow' as const, href: `/workflows/#${id}`, keywords })),
  ...kits.map(({ id, title, description, roles }) => ({ title, summary: description, kind: 'Starter kit' as const, href: `/kits/${id}/`, keywords: [getKitExample(id).flow, ...roles].join(' ') })),
  ...modules.map(({ id, title, description, category, features }) => ({ title, summary: description, kind: 'Module' as const, href: `/modules/${id}/`, keywords: [category, ...features].join(' ') })),
];
