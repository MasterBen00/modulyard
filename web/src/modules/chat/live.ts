import { ref } from 'vue'

/** What the server says: only that something happened, never a name or a text. */
export interface Signal { kind: 'READY' | 'MESSAGES' | 'CHANNEL' | 'TYPING' | 'LIST' | 'ALERT' | 'CALL' | 'NOTE' | 'CLOSED' | 'LOST'; channel?: string; person?: string; thread?: string }

/** Messages that wait for this person, for the menu. */
export const waiting = ref(0)
/** False while live updates are interrupted. */
export const connected = ref(true)

const listeners = new Set<(signal: Signal) => void>()
/** @returns stops listening */
export function hear(listener: (signal: Signal) => void) {
  listeners.add(listener)
  return () => void listeners.delete(listener)
}

function tell(signal: Signal) {
  if (signal.kind === 'READY') connected.value = true
  if (signal.kind === 'LOST') connected.value = false
  listeners.forEach((l) => l(signal))
}

/**
 * Listens for one person in one company. Browsers allow only a few open connections to a server, so of all tabs one listens and tells the others.
 * When that tab closes, another takes over.
 * @returns stops
 */
export function listen(who: string): () => void {
  const stop = new AbortController()
  const tabs = 'BroadcastChannel' in window ? new BroadcastChannel(`modulyard-chat ${who}`) : null
  if (tabs) tabs.onmessage = (event: MessageEvent<Signal>) => tell(event.data)
  const pass = (signal: Signal) => {
    if (stop.signal.aborted) return
    tabs?.postMessage(signal)
    tell(signal)
  }
  const work = () => new Promise<void>((done) => {
    let source: EventSource | null = null
    let timer = 0
    let tries = 0
    const open = () => {
      source = new EventSource('/api/chat/live')
      source.onmessage = (event: MessageEvent<string>) => {
        const signal = JSON.parse(event.data) as Signal
        tries = 0
        pass(signal)
        if (signal.kind === 'CLOSED') source?.close()
      }
      source.onerror = () => {
        pass({ kind: 'LOST' })
        // The browser tries again by itself, but gives up when the server answered with a problem.
        if (source?.readyState === EventSource.CLOSED) timer = window.setTimeout(() => { timer = 0; open() }, Math.min(30_000, 2 ** tries++ * 1000) + Math.random() * 1000)
      }
    }
    open()
    // After another network or a tunnel the old connection may look open for minutes and bring nothing. A new one starts with READY, and every room catches up.
    const back = () => {
      if (source?.readyState === EventSource.CLOSED && !timer) return
      source?.close()
      clearTimeout(timer)
      timer = 0
      open()
    }
    window.addEventListener('online', back)
    stop.signal.addEventListener('abort', () => { window.removeEventListener('online', back); source?.close(); clearTimeout(timer); done() })
  })
  if (navigator.locks && tabs) navigator.locks.request(`modulyard-chat ${who}`, { signal: stop.signal }, work).catch(() => { /* Stopped while it waited for its turn. */ })
  else void work()
  return () => { stop.abort(); tabs?.close() }
}
