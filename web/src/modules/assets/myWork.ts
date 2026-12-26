import { offlineWork } from '../../core/offlineWork'

export interface Check { id: string; text: string; needed: boolean; done: boolean; note: string | null }
export interface Part { itemId: string; name: string; quantity: string }
export interface Order { id: string; number: string; title: string; kind: string; priority: string; dueOn: string | null; state: string; asset: string; assetNumber: string; serial: string | null; place: string | null; instructions: string | null; askPayer: string | null; needsPermit: boolean; checks: Check[]; parts: Part[]; hoursToday: string; result: string | null; cause: string | null }
export interface Phone { company: string; today: string; orders: Order[]; items: { id: string; name: string }[] }
export interface Work { step: 'SAVE' | 'START' | 'FINISH'; at: string; payer?: string | null; checks?: Check[]; parts?: Part[]; day?: string; hours?: string | null; result?: string | null; cause?: string | null }
export type Job = { work: Work } | { photo: string }

export const causes = { WEAR: 'Worn out', MISUSE: 'Used wrongly', NO_CARE: 'Not looked after', PART: 'Bad part', POWER: 'Power or supply', ACCIDENT: 'Accident', OTHER: 'Something else' }

export function apply(known: Phone, subject: string, job: Job): Phone {
  if (!('work' in job)) return known
  const w = job.work
  if (w.step === 'FINISH') return { ...known, orders: known.orders.filter((o) => o.id !== subject) }
  const change = (o: Order): Order => (w.step === 'START' ? { ...o, state: 'STARTED', askPayer: null } : { ...o, checks: w.checks ?? o.checks, parts: w.parts ?? o.parts, hoursToday: w.day === known.today && w.hours != null ? w.hours : o.hoursToday, result: w.result ?? o.result, cause: w.cause ?? o.cause })
  return { ...known, orders: known.orders.map((o) => (o.id === subject ? change(o) : o)) }
}

export const myWork = () => offlineWork<Phone, Job>({
  page: '/work',
  load: '/api/assets/phone',
  apply,
  send: async (id, job, ask) => {
    if ('work' in job) return ask('POST', `/api/assets/phone/${id}`, job.work)
    const form = new FormData()
    form.append('file', new Blob([Uint8Array.from(atob(job.photo), (c) => c.charCodeAt(0))], { type: 'image/jpeg' }), 'Photo.jpg')
    return ask('POST', `/api/files/of/assets.work_order/${id}`, form)
  },
  // The hours belong to a day, so what was saved on another day is sent on its own.
  replaces: (older, newer) => 'work' in older && 'work' in newer && older.work.step === 'SAVE' && newer.work.step === 'SAVE' && older.work.day === newer.work.day,
})
