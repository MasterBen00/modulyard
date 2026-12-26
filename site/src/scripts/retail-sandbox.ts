export const openingCash = 5000;
export const retailProducts = [
  { name: 'Coffee beans', price: 1250, stock: 12 },
  { name: 'Tea tin', price: 775, stock: 8 },
  { name: 'Ceramic mug', price: 900, stock: 6 },
];

const currency = new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD' });
export const formatRetailMoney = (cents: number) => currency.format(cents / 100);

const steps = {
  ready: ['Open the till shift', `Open the shift with ${formatRetailMoney(openingCash)} in sample cash.`],
  open: ['Ring up a sale', 'Add products, then enter the cash your sample customer hands you.'],
  paid: ['Review the receipt', 'Check the change and remaining stock. Close the shift to see the expected drawer cash.'],
  closed: ['Shift closed', 'You can use the Retail shop kit to practise this workflow in the real app.'],
} as const;

export function initRetailSandbox(sandbox: HTMLElement) {
  const el = <T extends HTMLElement = HTMLElement>(selector: string) => sandbox.querySelector<T>(selector)!;
  const rows = Array.from(sandbox.querySelectorAll<HTMLElement>('[data-retail-product]'));
  const title = el('[data-retail-step]');
  const form = el<HTMLFormElement>('[data-retail-payment]');
  const cashInput = el<HTMLInputElement>('#retail-cash');
  const status = el('[data-retail-status]');
  const error = el('[data-retail-error]');
  const lines = el('[data-retail-lines]');
  const cashLines = sandbox.querySelectorAll<HTMLElement>('[data-retail-cash-line]');
  let state: keyof typeof steps = 'ready';
  let quantities = retailProducts.map(() => 0);
  let payment = 0;

  const total = () => retailProducts.reduce((sum, product, index) => sum + product.price * quantities[index], 0);

  function render() {
    const [heading, instruction] = steps[state];
    const paid = state === 'paid' || state === 'closed';
    const amount = total();
    title.textContent = heading;
    el('[data-retail-instruction]').textContent = instruction;
    el('[data-retail-open]').hidden = state !== 'ready';
    el('[data-retail-products]').hidden = state === 'ready';
    form.hidden = state !== 'open';
    el<HTMLButtonElement>('[data-retail-pay]').disabled = amount === 0;
    el('[data-retail-next]').hidden = !paid;
    el('[data-retail-close]').hidden = state !== 'paid';
    el('[data-retail-summary-title]').textContent = paid ? 'Sales receipt' : 'Sale summary';
    el('[data-retail-receipt-number]').hidden = !paid;
    el('[data-retail-empty]').hidden = amount > 0;
    el('[data-retail-total]').textContent = formatRetailMoney(amount);
    el('[data-retail-due]').textContent = formatRetailMoney(amount);
    el('[data-retail-paid]').textContent = formatRetailMoney(payment);
    el('[data-retail-change]').textContent = paid ? formatRetailMoney(payment - amount) : '';
    el('[data-retail-drawer]').textContent = state === 'ready' ? '—' : formatRetailMoney(openingCash + (paid ? amount : 0));
    for (const line of cashLines) line.hidden = !paid;

    const receiptItems: HTMLLIElement[] = [];
    rows.forEach((row, index) => {
      const product = retailProducts[index];
      const quantity = quantities[index];
      row.querySelector<HTMLElement>('[data-retail-quantity]')!.textContent = String(quantity);
      row.querySelector<HTMLElement>('[data-retail-stock]')!.textContent = String(product.stock - (paid ? quantity : 0));
      row.querySelector<HTMLButtonElement>('[data-retail-add]')!.disabled = state !== 'open' || quantity >= product.stock;
      row.querySelector<HTMLButtonElement>('[data-retail-remove]')!.disabled = state !== 'open' || quantity === 0;
      if (quantity > 0) {
        const item = document.createElement('li');
        const name = document.createElement('span');
        const price = document.createElement('strong');
        name.textContent = `${quantity} × ${product.name}`;
        price.textContent = formatRetailMoney(quantity * product.price);
        item.append(name, price);
        receiptItems.push(item);
      }
    });
    lines.replaceChildren(...receiptItems);
  }

  function transition(next: keyof typeof steps, message = '') {
    state = next;
    error.hidden = true;
    status.textContent = message;
    render();
    title.focus();
  }

  el('[data-retail-open]').addEventListener('click', () => transition('open', `Shift opened with ${formatRetailMoney(openingCash)} in the drawer.`));
  rows.forEach((row, index) => {
    const adjust = (delta: number) => {
      if (state !== 'open') return;
      quantities[index] = Math.max(0, Math.min(retailProducts[index].stock, quantities[index] + delta));
      error.hidden = true;
      render();
      status.textContent = `Cart total ${formatRetailMoney(total())}. Stock changes after payment.`;
    };
    row.querySelector('[data-retail-add]')?.addEventListener('click', () => adjust(1));
    row.querySelector('[data-retail-remove]')?.addEventListener('click', () => adjust(-1));
  });
  cashInput.addEventListener('input', () => { error.hidden = true; });
  form.addEventListener('submit', (event) => {
    event.preventDefault();
    const amount = total();
    if (state !== 'open' || amount === 0) return;
    const cash = Math.round(cashInput.valueAsNumber * 100);
    if (!Number.isFinite(cash) || cash < amount) {
      error.textContent = `Enter at least ${formatRetailMoney(amount)} to finish the sale.`;
      error.hidden = false;
      cashInput.focus();
      return;
    }
    payment = cash;
    transition('paid', `Sale complete. Give ${formatRetailMoney(payment - amount)} change. Stock has been updated.`);
  });
  el('[data-retail-close]').addEventListener('click', () => transition('closed', `Expected drawer cash is ${formatRetailMoney(openingCash + total())}, including the opening cash.`));
  el('[data-retail-reset]').addEventListener('click', () => {
    quantities = retailProducts.map(() => 0);
    payment = 0;
    form.reset();
    transition('ready');
  });
  render();
  el('[data-retail-workspace]').hidden = false;
}
