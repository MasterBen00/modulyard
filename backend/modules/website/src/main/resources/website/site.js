// The website works without this. It only saves people a click.
document.querySelectorAll('select[data-go]').forEach((select) => {
  select.addEventListener('change', () => select.form.requestSubmit())
  const button = select.form.querySelector('button')
  if (button) button.hidden = true
})
// A second press must not send a form twice.
document.addEventListener('submit', (event) => {
  const button = event.submitter
  if (button instanceof HTMLButtonElement) setTimeout(() => { button.disabled = true; button.dataset.sent = '' }, 0)
})
window.addEventListener('pageshow', () => document.querySelectorAll('button[data-sent]').forEach((button) => { button.disabled = false }))

if (matchMedia('(max-width: 760px)').matches) for (const box of document.querySelectorAll('details[data-small]')) box.open = false
