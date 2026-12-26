export interface Visit { id: string; dock: string; number: string; purpose: 'IN' | 'OUT'; state: 'PLANNED' | 'ARRIVED' | 'WORKING' | 'DONE' | 'MISSED'; startsAt: string; minutes: number; contact: string | null; vehicle: string | null; papers: number; loaded: number; arrivedAt: string | null }

export const STATES: Record<Visit['state'], { title: string; color: 'neutral' | 'info' | 'warning' | 'success' | 'error' }> = {
  PLANNED: { title: 'Expected', color: 'neutral' }, ARRIVED: { title: 'Here', color: 'warning' }, WORKING: { title: 'At the door', color: 'info' }, DONE: { title: 'Left', color: 'success' }, MISSED: { title: 'Did not come', color: 'error' },
}

/** What somebody at the doors should know now. */
export function note(visit: Visit, now: number): string {
  const since = (moment: string) => Math.floor((now - Date.parse(moment)) / 60_000)
  if (visit.state === 'PLANNED' && since(visit.startsAt) > 15) return `${since(visit.startsAt)} minutes late`
  if (visit.state === 'ARRIVED' && visit.arrivedAt) {
    // Who comes early waits from the agreed time on.
    const waits = Math.min(since(visit.arrivedAt), since(visit.startsAt))
    if (waits > 0) return `Waits for ${waits} minutes`
  }
  return ''
}
