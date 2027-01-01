import { ref } from 'vue'

export interface Recent { to: string; title: string; about: string }

const KEY = 'modulyard-recents'
const KEEP = 12
/** What somebody opened last, newest first, for each person and company on this device. */
const all = ref<Record<string, Recent[]>>(read())

function read(): Record<string, Recent[]> {
  try { return JSON.parse(localStorage.getItem(KEY) ?? '{}') } catch { return {} }
}

export const recentsOf = (who: string) => all.value[who] ?? []
export function opened(who: string, page: Recent) {
  const [last] = recentsOf(who)
  if (last?.to === page.to && last.title === page.title) return
  all.value = { ...all.value, [who]: [page, ...recentsOf(who).filter((r) => r.to !== page.to)].slice(0, KEEP) }
  // A full or closed storage only means that the list ends with this visit.
  try { localStorage.setItem(KEY, JSON.stringify(all.value)) } catch { /* kept in memory */ }
}
/** Names of customers and orders may not stay on a shared computer. */
export function forgetRecents() {
  all.value = {}
  localStorage.removeItem(KEY)
}
