import { useQueryClient } from '@tanstack/vue-query'

export interface Proof { id: string; answerId: string | null; name: string; type: string; size: number; sha256: string; note: string | null; person: string; at: string; takenAt: string | null }
export interface ActionLine { id: string; number: string; title: string; state: string; assignee: string | null; dueOn: string; late: boolean }
export interface Question { id: string; section: string | null; text: string; kind: 'CHECK' | 'NUMBER' | 'TEXT'; unit: string | null; lowest: string | null; highest: string | null; critical: boolean; photo: boolean; answer: 'GOOD' | 'BAD' | 'SKIP' | null; number: string | null; note: string | null; at: string | null; photos: string[] }
export interface Inspection { id: string; number: string; name: string; place: string | null; dueOn: string; state: string; assignee: string | null; instructions: string | null; questions: Question[] }
export interface Control { id: string; name: string; kind: string; works: string; assignee: string | null; proofId: string | null; proof: string | null; proofAt: string | null; proofBy: string | null; lastDone: string | null; late: number }
export interface Rating { chance: number; effect: number; chanceNow: number; effectNow: number; level: string; note: string | null; person: string | null; at: string }

export const levels: Record<string, string> = { LOW: 'Low', MEDIUM: 'Medium', HIGH: 'High', EXTREME: 'Extreme' }
/** Always shown together with the word or the score, never as the only sign. */
export const levelLook: Record<string, string> = { LOW: 'bg-success/15', MEDIUM: 'bg-warning/20', HIGH: 'bg-warning/45', EXTREME: 'bg-error/30' }
export const actionStates: Record<string, string> = { OPEN: 'Open', DONE: 'To be confirmed', CLOSED: 'Confirmed', CANCELLED: 'Not needed' }
export const works: Record<string, string> = { UNKNOWN: 'not checked yet', WELL: 'works well', PARTLY: 'works partly', NOT: 'does not work' }
export const answers: Record<string, string> = { GOOD: 'Good', BAD: 'Not good', SKIP: 'Does not apply' }

/** Empty text means nothing was filled in. */
export const orNull = (text: string | null | undefined) => (text?.trim() ? text.trim() : null)

/** Forgets what the screen knows about records, so all of it is read again. */
export function useRefresh() {
  const client = useQueryClient()
  return () => Promise.all([['record'], ['list'], ['side']].map((queryKey) => client.invalidateQueries({ queryKey })))
}
