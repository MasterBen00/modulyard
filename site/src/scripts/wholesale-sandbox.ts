export const products = [
  { name: 'Canvas tote', price: 850, stock: 24, quantity: 4 },
  { name: 'Counter display', price: 1800, stock: 12, quantity: 2 },
  { name: 'Gift box', price: 375, stock: 40, quantity: 0 },
];

export const stages = [
  { title: 'Create quote', instruction: 'Choose quantities and create a quote for the sample customer.' },
  { title: 'Confirm order', instruction: 'Assume the customer accepted. Confirm the order to reserve the items.' },
  { title: 'Ship stock', instruction: 'Ship the reserved items. This simulation also posts the invoice for the shipped order.' },
  { title: 'Record payment', instruction: 'Record the full sample payment against the outstanding invoice.' },
  { title: 'Sale complete', instruction: 'The stock has shipped and the invoice is settled. Use the Wholesale kit to practise with the real app.' },
];

const currency = new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD' });
export const formatMoney = (cents: number) => currency.format(cents / 100);

const updates = [
  'Quote created. Stock is still available until you confirm the order.',
  'Order confirmed. The quantities are reserved, but on-hand stock is unchanged.',
  'Stock shipped. On-hand quantities decreased, reservations cleared, and the invoice is now due.',
  'Payment recorded. The invoice is settled and the balance due is $0.00.',
];

export function initWholesaleSandbox(sandbox: HTMLElement) {
  const workspace = sandbox.querySelector<HTMLElement>('[data-sandbox-workspace]')!;
  const form = workspace.querySelector<HTMLFormElement>('[data-sandbox-form]')!;
  const fields = Array.from(form.querySelectorAll<HTMLInputElement>('[data-sandbox-qty]'));
  const rows = Array.from(form.querySelectorAll<HTMLElement>('[data-sandbox-product]'));
  const title = workspace.querySelector<HTMLElement>('[data-sandbox-title]')!;
  const instruction = workspace.querySelector<HTMLElement>('[data-sandbox-instruction]')!;
  const action = form.querySelector<HTMLButtonElement>('[data-sandbox-action]')!;
  const submit = form.querySelector<HTMLElement>('[data-sandbox-submit]')!;
  const liveTotal = form.querySelector<HTMLElement>('[data-sandbox-total]')!;
  const error = form.querySelector<HTMLElement>('[data-sandbox-error]')!;
  const change = workspace.querySelector<HTMLElement>('[data-sandbox-change]')!;
  const finish = workspace.querySelector<HTMLElement>('[data-sandbox-finish]')!;
  const steps = workspace.querySelectorAll<HTMLElement>('[data-sandbox-step]');
  const values = new Map(Array.from(workspace.querySelectorAll<HTMLElement>('[data-sandbox-value]'), (node) => [node.dataset.sandboxValue, node]));
  let stage = 0;

  function render() {
    const quantities = fields.map((field) => field.valueAsNumber || 0);
    const total = products.reduce((sum, product, index) => sum + product.price * quantities[index], 0);
    const complete = stage === stages.length - 1;
    title.textContent = stages[stage].title;
    instruction.textContent = stages[stage].instruction;
    action.textContent = stages[stage].title;
    submit.hidden = complete;
    liveTotal.textContent = formatMoney(total);
    finish.hidden = !complete;

    for (const [index, step] of steps.entries()) {
      step.toggleAttribute('data-done', index < stage);
      if (index === stage) step.setAttribute('aria-current', 'step');
      else step.removeAttribute('aria-current');
    }
    for (const [index, row] of rows.entries()) {
      fields[index].disabled = stage > 0;
      row.querySelector<HTMLElement>('[data-on-hand]')!.textContent = String(products[index].stock - (stage >= 3 ? quantities[index] : 0));
      row.querySelector<HTMLElement>('[data-reserved]')!.textContent = String(stage === 2 ? quantities[index] : 0);
    }
    const summary = {
      total: formatMoney(total), quote: stage === 0 ? 'Draft' : stage === 1 ? 'Created' : 'Accepted',
      order: stage >= 2 ? 'Confirmed' : '—', shipment: stage >= 3 ? 'Shipped' : stage === 2 ? 'Reserved' : '—',
      invoice: complete ? 'Settled' : stage === 3 ? 'Posted' : '—',
      balance: complete ? formatMoney(0) : stage === 3 ? formatMoney(total) : '—',
    };
    for (const [key, value] of Object.entries(summary)) values.get(key)!.textContent = value;
  }

  form.addEventListener('input', () => { error.hidden = true; render(); });
  form.addEventListener('submit', (event) => {
    event.preventDefault();
    if (stage >= stages.length - 1) return;
    if (stage === 0 && !fields.some((field) => field.valueAsNumber > 0)) {
      error.textContent = 'Add at least one item to create a quote.';
      error.hidden = false;
      fields[0].focus();
      return;
    }
    change.textContent = updates[stage];
    stage += 1;
    render();
    title.focus();
  });
  workspace.querySelector('[data-sandbox-reset]')?.addEventListener('click', () => {
    form.reset();
    stage = 0;
    error.hidden = true;
    change.textContent = '';
    render();
    title.focus();
  });
  render();
  workspace.hidden = false;
}
