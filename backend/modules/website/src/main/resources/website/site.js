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

if (matchMedia('(max-width: 860px)').matches) for (const box of document.querySelectorAll('details[data-small]')) box.open = false

// A tick shows its products at once.
document.querySelectorAll('form[data-now]').forEach((form) => form.addEventListener('change', (event) => { if (event.target.type === 'checkbox') form.requestSubmit() }))
// Empty fields only make the address longer.
document.querySelectorAll('.filters form, .bar form').forEach((form) => form.addEventListener('formdata', (event) => {
  for (const [name, value] of [...event.formData]) if (value === '') event.formData.delete(name)
}))

// An open menu closes with a press beside it or on Escape.
const menus = document.querySelectorAll('details[data-close]')
document.addEventListener('click', (event) => menus.forEach((menu) => { if (!menu.contains(event.target)) menu.open = false }))
document.addEventListener('keydown', (event) => {
  if (event.key !== 'Escape') return
  menus.forEach((menu) => { if (menu.open) { menu.open = false; menu.querySelector('summary').focus() } })
  document.querySelector('.guesses')?.remove()
})

// A small picture takes the place of the large one.
document.querySelectorAll('[data-shots]').forEach((shots) => {
  const large = shots.querySelector('.shot img'), small = shots.querySelectorAll('.more a')
  small[0]?.setAttribute('aria-current', 'true')
  small.forEach((link) => link.addEventListener('click', (event) => {
    event.preventDefault()
    const picture = link.querySelector('img')
    large.srcset = picture.srcset
    large.src = picture.src
    small.forEach((other) => other.removeAttribute('aria-current'))
    link.setAttribute('aria-current', 'true')
  }))
})

// Suggestions while somebody types. Enter still searches as always.
document.querySelectorAll('input[data-find]').forEach((field) => {
  let wait, asked = 0
  const close = () => field.form.querySelector('.guesses')?.remove()
  field.addEventListener('input', () => {
    clearTimeout(wait)
    const text = field.value.trim(), turn = ++asked
    if (text.length < 2) return close()
    wait = setTimeout(async () => {
      try {
        const answer = await fetch(`${field.dataset.find}?q=${encodeURIComponent(text)}`)
        const found = answer.ok ? await answer.json() : []
        if (turn !== asked) return
        close()
        if (!found.length) return
        const list = document.createElement('ul')
        list.className = 'guesses'
        for (const one of found) {
          const link = document.createElement('a'), picture = document.createElement(one.picture ? 'img' : 'i'), name = document.createElement('span'), price = document.createElement('strong')
          link.href = one.address
          if (one.picture) { picture.src = one.picture; picture.alt = '' }
          name.textContent = one.name
          price.textContent = one.price ?? ''
          link.append(picture, name, price)
          list.append(document.createElement('li'))
          list.lastChild.append(link)
        }
        field.form.append(list)
      } catch { /* The search itself still works. */ }
    }, 180)
  })
  field.form.addEventListener('focusout', (event) => { if (!field.form.contains(event.relatedTarget)) setTimeout(close, 150) })
})
