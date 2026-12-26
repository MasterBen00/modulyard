export const workflowCategories = ['Sales', 'Purchasing & stock', 'Retail', 'Projects', 'Administration'] as const;

type Workflow = {
  id: string;
  title: string;
  category: (typeof workflowCategories)[number];
  summary: string;
  keywords: string;
  steps: [string, string, string];
  links: { href: string; label: string }[];
};

export const workflows: Workflow[] = [
  {
    id: 'wholesale-sale', title: 'Take an order from quote to payment', category: 'Sales',
    summary: 'Quote a customer, ship the goods, and settle the invoice.',
    keywords: 'wholesale quote order dispatch delivery invoice accounting receipt cash',
    steps: [
      'In Sales → Quotes, finish the quote and use Customer accepted to create a draft order.',
      'Confirm the order, open its stock delivery and record what shipped.',
      'Start and post the invoice, then post a receipt against it. Check that the invoice is Settled.',
    ],
    links: [
      { href: '/demo/#order-to-payment', label: 'See the steps in screenshots' },
      { href: '/how-it-works/?kit=wholesale#wholesale-first-run', label: 'Try it with sample data' },
    ],
  },
  {
    id: 'customer-return', title: 'Handle a customer return', category: 'Sales',
    summary: 'Record goods coming back and review the credit or refund.',
    keywords: 'rma returns exchange credit note reversal refund stock customer order',
    steps: [
      'Open the original sales order and choose Start a return.',
      'Check the returned lines and quantities. When the goods arrive, use Received and checked.',
      'Review the resulting stock and accounting records and verify which quantities and amounts were credited.',
    ],
    links: [{ href: '/modules/sales/', label: 'View the Sales module' }],
  },
  {
    id: 'partial-receipt', title: 'Receive a partial supplier shipment', category: 'Purchasing & stock',
    summary: 'Receive what arrived and keep the rest visible on the order.',
    keywords: 'purchase order supplier receipt split delivery partial shipment stock inventory quantity goods',
    steps: [
      'Open the goods receipt linked to the placed purchase order.',
      'Check the items and enter the quantities actually received. Review the warehouse before choosing Receive.',
      'Return to the purchase order and check the received quantities and what is still due.',
    ],
    links: [
      { href: '/demo/#wholesale-workflow', label: 'See the purchasing workflow' },
      { href: '/modules/purchasing/', label: 'View the Purchasing module' },
    ],
  },
  {
    id: 'supplier-prices', title: 'Update a supplier price list', category: 'Purchasing & stock',
    summary: 'Compare the prices in a supplier’s spreadsheet before saving changes.',
    keywords: 'import csv xlsx upload procurement excel catalogue vendor pricing',
    steps: [
      'Open Purchasing → Supplier’s price list and select the supplier and effective date.',
      'Upload the CSV or XLSX file, map the columns, and compare the rows.',
      'Resolve unmatched items and select the prices you intend to save.',
    ],
    links: [{ href: '/how-it-works/migration/#import', label: 'Read the verified import steps' }],
  },
  {
    id: 'stock-count', title: 'Count stock in a warehouse', category: 'Purchasing & stock',
    summary: 'Compare observed quantities with the stock records.',
    keywords: 'inventory audit reconcile shelf bin warehouse variance adjustment counted quantity lot',
    steps: [
      'Open Stock → Stock counts and choose the warehouse or area to count.',
      'Start the count and enter observed quantities at the listed locations.',
      'Review differences with the stock owner before posting any corrections.',
    ],
    links: [{ href: '/modules/inventory/', label: 'View the Inventory module' }],
  },
  {
    id: 'till-sale', title: 'Ring up a cash sale at the till', category: 'Retail',
    summary: 'Open a shift, scan an item, and finish a practice checkout.',
    keywords: 'retail pos register cashier till payment drawer receipt checkout',
    steps: [
      'Open the till and select the cashier. Check the opening cash and enter the cashier PIN.',
      'Add the item and choose Pay. Enter the cash received and choose Finish the sale.',
      'Keep the receipt number and confirm the sale appears in Point of sale → Sales.',
    ],
    links: [{ href: '/how-it-works/retail/#retail-first-run', label: 'Follow the Retail checklist' }],
  },
  {
    id: 'close-shift', title: 'Count the drawer and close the till shift', category: 'Retail',
    summary: 'Compare counted cash with the result of a shift.',
    keywords: 'retail pos register cashier end of day drawer close shift till reconcile counted cash',
    steps: [
      'Connect the till and wait for queued sales to sync.',
      'Choose More → Close the shift. Count the drawer and enter the amount.',
      'Check the summary and record the reason for any difference.',
    ],
    links: [{ href: '/how-it-works/retail/#retail-first-run', label: 'Practise opening and closing a shift' }],
  },
  {
    id: 'bill-hours', title: 'Invoice approved project hours', category: 'Projects',
    summary: 'Move from assigned client work to a draft invoice.',
    keywords: 'agency timesheets billable time project task client billing approval invoice',
    steps: [
      'Open a client project using By time billing and assign the task.',
      'Log time against the task, review the entries, and approve the eligible time.',
      'On the project, choose Make invoice. Check the client, billable hours, and rates in the draft.',
    ],
    links: [
      { href: '/demo/#agency-approved', label: 'See the approved time entry' },
      { href: '/demo/#agency-invoice', label: 'See the draft invoice' },
    ],
  },
  {
    id: 'backup-recovery', title: 'Rehearse restoring a backup', category: 'Administration',
    summary: 'Make sure you can recover both records and uploaded files.',
    keywords: 'backup restore recovery database postgres attachments deployment go live data',
    steps: [
      'Check that the backup contains the database dump, file archive, and metadata.',
      'Restore to an isolated instance with access to the matching secrets.',
      'Sign in and open representative records and attachments. Record the recovery time.',
    ],
    links: [{ href: '/how-it-works/go-live/#backups', label: 'Read the backup and recovery guide' }],
  },
];
