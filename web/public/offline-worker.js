// Lets one screen, such as the one of drivers, open without a connection. The address it is registered with names the page. It never looks at /api.
//
// A page and its files belong together. So the files of the running screen are kept as a set, and only once that screen has started well.
const PAGE = new URL(location.href).searchParams.get('page')
const SHELL = `offline${PAGE}`

self.addEventListener('install', () => self.skipWaiting())
self.addEventListener('activate', (event) => event.waitUntil(self.clients.claim()))

self.addEventListener('message', (event) => {
  if (event.data?.type === 'keep') event.waitUntil(keep(event.data).then((ok) => event.source?.postMessage({ type: 'kept', ok })))
})

async function keep({ entry, files }) {
  const cache = await caches.open(SHELL)
  const page = await fetch(PAGE, { cache: 'no-store' })
  if (!page.ok) return false
  // A newer version was put on the server since this page was opened. The next reload brings it.
  if (!(await page.clone().text()).includes(entry)) return false
  const wanted = [...new Set([entry, ...files])]
  await Promise.all(wanted.map(async (file) => {
    if (!(await cache.match(file))) await cache.add(file)
  }))
  await cache.put(PAGE, page)
  for (const old of await cache.keys()) {
    const path = new URL(old.url).pathname
    if (path !== PAGE && !wanted.includes(path)) await cache.delete(old)
  }
  return true
}

self.addEventListener('fetch', (event) => {
  const url = new URL(event.request.url)
  if (event.request.method !== 'GET' || url.origin !== location.origin || url.pathname.startsWith('/api/')) return
  event.respondWith(event.request.mode === 'navigate' ? open(event.request) : file(event.request, url.pathname))
})

async function open(request) {
  try {
    const answer = await fetch(request, { signal: AbortSignal.timeout(6000) })
    if (answer.status < 500) return answer
  } catch { /* no connection */ }
  return (await caches.match(PAGE, { cacheName: SHELL })) ?? fetch(request)
}

async function file(request, path) {
  return (await caches.match(path, { cacheName: SHELL })) ?? fetch(request)
}
