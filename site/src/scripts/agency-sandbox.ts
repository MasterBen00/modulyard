const steps = [
  ['Log billable time', 'Enter the time spent on Homepage design. The sample Designer rate is $65 per hour.', 'Submit time for approval'],
  ['Approve the time entry', 'Switch to the reviewer role and check the entry before approving it.', 'Approve time'],
  ['Create a draft invoice', 'The approved hours can now be billed. Create a draft using the project rate.', 'Create draft invoice'],
  ['Review the draft invoice', 'Check the billed hours, hourly rate, and total. The invoice stays in draft.', ''],
];
const money = new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD' });

export function initAgencySandbox(sandbox: HTMLElement) {
  const find = <T extends HTMLElement = HTMLElement>(selector: string) => sandbox.querySelector<T>(selector)!;
  const form = find<HTMLFormElement>('[data-agency-form]');
  const title = find('#agency-step');
  const hours = find<HTMLInputElement>('#agency-hours');
  const status = find('[data-agency-status]');
  let stage = 0;
  let submitted = 0;

  function render() {
    const [heading, instruction, action] = steps[stage];
    title.textContent = heading;
    find('[data-agency-instruction]').textContent = instruction;
    find('[data-agency-action]').textContent = action;
    find('[data-agency-input]').hidden = stage !== 0;
    hours.disabled = stage !== 0;
    form.hidden = stage === 3;
    find('[data-agency-next]').hidden = stage !== 3;
    find('[data-agency-time]').textContent = ['Not submitted', 'Waiting for approval', 'Approved', 'Billed in draft'][stage];
    find('[data-agency-approved]').textContent = stage >= 2 ? `${submitted} h` : '—';
    find('[data-agency-invoice]').textContent = stage === 3 ? 'Draft' : '—';
    find('[data-agency-total]').textContent = stage === 3 ? money.format(submitted * 65) : '—';
    find('[data-agency-line]').hidden = stage !== 3;
    find('[data-agency-line-text]').textContent = `Homepage design · ${submitted} h × $65.00`;
  }

  form.addEventListener('submit', (event) => {
    event.preventDefault();
    if (stage >= 3) return;
    if (stage === 0) submitted = hours.valueAsNumber;
    const messages = [`Submitted ${submitted} hours for review.`, `Approved ${submitted} hours at $65 per hour.`, 'Draft created. Review the invoice line and total.'];
    status.textContent = messages[stage];
    stage += 1;
    render();
    title.focus();
  });
  find('[data-agency-reset]').addEventListener('click', () => {
    form.reset();
    stage = 0;
    submitted = 0;
    status.textContent = '';
    render();
    title.focus();
  });
  render();
  find('[data-agency-workspace]').hidden = false;
}
