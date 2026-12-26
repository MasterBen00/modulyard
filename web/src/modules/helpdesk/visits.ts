import { offlineWork } from '../../core/offlineWork'
import { company } from '../../core/session'

export interface Step { id: string; text: string; needed: boolean; done: boolean; note: string | null }
export interface Part { text: string; quantity: string }
export interface Visit { id: string; number: string; title: string; customer: string | null; phone: string | null; address: string; startsAt: string | null; minutes: number; state: string; memberId: string | null; member: string | null; needsSign: boolean; instructions: string | null; report: string | null; steps: Step[]; parts: Part[] }
export interface Phone { company: string; today: string; visits: Visit[] }
export interface Work { state: string; at: string; steps: Step[]; parts: Part[]; report: string | null; signer?: string; signature?: string | null; noSignature?: string }
export type Job = { work: Work } | { photo: string }

/** The day of the company, which can be another one than that of this phone. */
export const dayOf = (moment: string) => new Intl.DateTimeFormat('en-CA', { timeZone: company.value?.timeZone }).format(new Date(moment))
export const states: Record<string, string> = { PLANNED: 'Planned', ON_WAY: 'On the way', WORKING: 'There', DONE: 'Done', CANCELLED: 'Cancelled' }

export function apply(known: Phone, subject: string, job: Job): Phone {
  if (!('work' in job)) return known
  const { state, steps, parts, report } = job.work
  // A finished visit leaves the list.
  if (state === 'DONE') return { ...known, visits: known.visits.filter((v) => v.id !== subject) }
  return { ...known, visits: known.visits.map((v) => (v.id === subject ? { ...v, state, steps, parts, report } : v)) }
}

export const myVisits = () => offlineWork<Phone, Job>({
  page: '/visits',
  load: '/api/m/helpdesk/visits/mine',
  apply,
  send: async (id, job, ask) => {
    if ('work' in job) return ask('POST', `/api/m/helpdesk/visits/${id}/work`, job.work)
    const form = new FormData()
    form.append('file', new Blob([Uint8Array.from(atob(job.photo), (c) => c.charCodeAt(0))], { type: 'image/jpeg' }), 'Photo.jpg')
    return ask('POST', `/api/files/of/helpdesk.visit/${id}`, form)
  },
  // Every work job holds everything, so only the newest one matters while the visit stays in the same state.
  replaces: (older, newer) => 'work' in older && 'work' in newer && older.work.state === newer.work.state,
})
