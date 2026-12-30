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

const calm = matchMedia('(prefers-reduced-motion: reduce)')
const sign = (path) => `<svg viewBox="0 0 24 24" aria-hidden="true"><path d="${path}"/></svg>`

// Slides get buttons. Those that go on by themselves can always be stopped.
document.querySelectorAll('[data-slides]').forEach((show) => {
  const reel = show.querySelector('.reel'), many = reel.children.length
  if (many < 2) return
  const bar = document.createElement('div'), place = document.createElement('span')
  bar.className = 'turn'
  const press = (name, path, work) => {
    const button = document.createElement('button')
    button.type = 'button'
    button.innerHTML = sign(path)
    button.setAttribute('aria-label', name)
    button.addEventListener('click', work)
    bar.append(button)
    return button
  }
  const now = () => Math.round(reel.scrollLeft / Math.max(1, reel.clientWidth))
  const go = (to) => reel.scrollTo({ left: ((to + many) % many) * reel.clientWidth, behavior: calm.matches ? 'auto' : 'smooth' })
  const tell = () => { place.textContent = `${Math.min(many, now() + 1)} of ${many}` }
  let runs = show.dataset.slides === 'moves' && !calm.matches, held = false
  press('Slide before', 'm15 5-7 7 7 7', () => { stop(); go(now() - 1) })
  bar.append(place)
  press('Next slide', 'm9 5 7 7-7 7', () => { stop(); go(now() + 1) })
  const pause = show.dataset.slides === 'moves' ? press('', '', () => { runs = !runs; mark() }) : null
  function mark() {
    if (!pause) return
    pause.innerHTML = sign(runs ? 'M9 5v14M15 5v14' : 'M8 5l11 7-11 7z')
    pause.setAttribute('aria-label', runs ? 'Stop the slides' : 'Let the slides go on')
  }
  function stop() { runs = false; mark() }
  reel.addEventListener('scroll', tell, { passive: true })
  reel.addEventListener('keydown', (event) => {
    if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') return
    event.preventDefault()
    stop()
    go(now() + (event.key === 'ArrowLeft' ? -1 : 1))
  })
  reel.addEventListener('pointerdown', stop)
  show.addEventListener('mouseenter', () => { held = true })
  show.addEventListener('mouseleave', () => { held = false })
  if (pause) setInterval(() => { if (runs && !held && !document.hidden && !show.contains(document.activeElement)) go(now() + 1) }, 6000)
  mark()
  tell()
  reel.after(bar)
})

// The video service is asked only after somebody pressed play.
document.querySelectorAll('a[data-video]').forEach((link) => link.addEventListener('click', (event) => {
  if (event.ctrlKey || event.metaKey || event.shiftKey) return
  event.preventDefault()
  const frame = document.createElement('iframe')
  frame.src = link.dataset.video
  frame.title = link.dataset.name
  frame.allow = 'autoplay; fullscreen; picture-in-picture'
  frame.allowFullscreen = true
  link.replaceWith(frame)
  frame.focus()
}))

// The time that is left. People who hear the page are told the day itself.
document.querySelectorAll('[data-until]').forEach((part) => {
  const clock = part.querySelector('.clock'), end = Number(part.dataset.until)
  const fields = ['days', 'hours', 'minutes', 'seconds'].map((name) => {
    const box = document.createElement('b'), number = document.createElement('span'), word = document.createElement('small')
    word.textContent = name
    box.append(number, word)
    clock.append(box)
    return number
  })
  let timer = 0
  const tick = () => {
    const left = Math.floor((end - Date.now()) / 1000)
    if (left < 0) {
      clearInterval(timer)
      part.remove()
      return
    }
    ;[Math.floor(left / 86400), Math.floor(left / 3600) % 24, Math.floor(left / 60) % 60, left % 60].forEach((n, i) => { fields[i].textContent = String(n).padStart(2, '0') })
  }
  clock.hidden = false
  timer = setInterval(tick, 1000)
  tick()
})
