import { post } from './api'

/** Its own small worker, next to the ones that open screens without a connection. No page lies below this address. */
const SCOPE = '/push/'

/** Why this browser cannot show notifications while the app is closed, or null when it can. */
export function whyNot(): string | null {
  if (!window.isSecureContext) return 'This works only when the app is opened at an address that starts with https://.'
  const ready = 'serviceWorker' in navigator && 'PushManager' in window && 'Notification' in window
  if (!ready && /iPhone|iPad/.test(navigator.userAgent)) return 'On an iPhone or iPad, first add this app to your home screen: tap Share, then Add to Home Screen. Open it from there and come back to this page.'
  if (!ready) return 'This browser cannot show notifications while the app is closed.'
  return Notification.permission === 'denied' ? 'Notifications are blocked for this site. Allow them in the settings of your browser, then come back.' : null
}

const known = async () => ('serviceWorker' in navigator ? await navigator.serviceWorker.getRegistration(SCOPE) : undefined)

/** The address of this browser when notifications are on here. */
export async function here(): Promise<string | null> {
  const found = await known()
  if (!found?.scope.endsWith(SCOPE)) return null
  return (await found.pushManager?.getSubscription())?.endpoint ?? null
}

export async function switchOn(key: string): Promise<void> {
  if ((await Notification.requestPermission()) !== 'granted') throw new Error('Your browser did not allow notifications.')
  const registration = await navigator.serviceWorker.register('/push-worker.js', { scope: SCOPE })
  await active(registration)
  const old = await registration.pushManager.getSubscription()
  if (old && toText(old.options.applicationServerKey) !== key) await old.unsubscribe()
  const made = await registration.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: key })
  await post('/api/push', { endpoint: made.endpoint, publicKey: toText(made.getKey('p256dh')), auth: toText(made.getKey('auth')) })
}

/** The next person on this computer must not see what was meant for this one. */
export async function switchOff(): Promise<void> {
  const found = await known()
  if (!found?.scope.endsWith(SCOPE)) return
  await (await found.pushManager?.getSubscription())?.unsubscribe()
  await found.unregister()
}

function active(registration: ServiceWorkerRegistration): Promise<void> {
  const worker = registration.installing ?? registration.waiting
  if (registration.active || !worker) return Promise.resolve()
  return new Promise((done) => worker.addEventListener('statechange', () => { if (worker.state === 'activated') done() }))
}

export function toText(bytes: ArrayBuffer | null): string {
  return bytes ? btoa(String.fromCharCode(...new Uint8Array(bytes))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '') : ''
}
