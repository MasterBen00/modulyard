export interface Goal { id: string; employeeId: string; person: string; name: string; about: string | null; dueOn: string | null; progress: number; state: string }
export interface Review {
  id: string; mine: boolean; person: string; reviewer: string; state: 'WRITING' | 'SHARED' | 'SEEN'; startsOn: string; endsOn: string; dueOn: string; selfText: string | null; text: string | null; rating: number | null
  plan: string | null; planUntil: string | null; sharedOn: string | null; answer: string | null; asked: number; feedback: { person: string; question: string; answer: string | null; answeredOn: string | null }[]
}
export interface Colleague { id: string; name: string }
export interface Growth { employee: boolean; goals: Goal[]; reviews: Review[]; asked: { id: string; person: string; question: string }[]; teamGoals: Goal[]; writing: Review[]; team: Colleague[]; colleagues: Colleague[] }
export const goalStates: Record<string, string> = { OPEN: 'Open', DONE: 'Reached', DROPPED: 'Dropped' }
export const reviewStates: Record<string, string> = { WRITING: 'Being written', SHARED: 'Ready to read', SEEN: 'Read' }
export const ratings: Record<number, string> = { 1: '1, far below what is needed', 2: '2, below what is needed', 3: '3, as needed', 4: '4, better than needed', 5: '5, far better than needed' }
