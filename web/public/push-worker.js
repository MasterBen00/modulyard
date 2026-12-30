// Shows notifications while the app is closed. It keeps nothing and never looks at any page or request.
self.addEventListener('install', () => self.skipWaiting())
self.addEventListener('activate', (event) => event.waitUntil(self.clients.claim()))

self.addEventListener('push', (event) => {
  const said = event.data ? event.data.json() : { title: 'Modulyard', text: 'There is something new.', path: '/' }
  event.waitUntil(self.registration.showNotification(said.title, { body: said.text, icon: '/icon-192.png', badge: '/icon-192.png', data: { path: said.path }, tag: said.path }))
})

self.addEventListener('notificationclick', (event) => {
  event.notification.close()
  // Only an address inside this app.
  const path = String(event.notification.data?.path ?? '/')
  const address = new URL(path, self.location.origin)
  const target = address.origin === self.location.origin ? address.href : self.location.origin
  event.waitUntil(self.clients.matchAll({ type: 'window', includeUncontrolled: true }).then(async (windows) => {
    const open = windows.find((w) => w.url === target)
    return open ? open.focus() : self.clients.openWindow(target)
  }))
})
