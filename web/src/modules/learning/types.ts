/** One piece of what is said in a video, in seconds. */
export interface Cue { at: number; to: number; text: string }
export interface Block { captions?: Cue[] | null; type: 'TEXT' | 'VIDEO' | 'PICTURE' | 'FILE' | 'LINK' | 'PACKAGE'; text?: string | null; file?: string | null; url?: string | null }
export interface Pack { file: string; name: string; standard: 'SCORM_12' | 'SCORM_2004' | 'XAPI'; items: { title: string; address: string }[] }
export interface Draw { bank: string | null; count: number | null }
export interface Quiz { draws: Draw[]; minutes: number | null; attempts: number | null; pass: string; shuffle: boolean; show: 'SCORE' | 'MARKS' | 'ANSWERS' }
export interface Task { most: string; pass: string; files: boolean }
export type Kind = 'PAGE' | 'QUIZ' | 'ASSIGNMENT' | 'SESSION' | 'PRACTICE' | 'PACKAGE'
export interface Lesson { key: string; kind: Kind; title: string | null; required: boolean; minutes: number | null; blocks: Block[]; quiz: Quiz | null; task: Task | null }
export interface Section { key: string; title: string | null; lessons: Lesson[] }
export interface Content { inOrder: boolean; certificate: boolean; validMonths: number | null; sections: Section[] }
export interface Issue { stop: boolean; text: string; lesson: string | null }
export interface Editor {
  id: string; name: string; state: 'DRAFT' | 'LIVE' | 'CLOSED'; saved: number; changed: boolean; canEdit: boolean; content: Content; issues: Issue[]
  versions: { number: number; publishedAt: string; person: string | null; note: string | null; learning: number; done: number }[]; banks: Record<string, string>; files: Record<string, string>
}

export interface Step { key: string; kind: Kind; title: string; required: boolean; minutes: number | null; state: 'DONE' | 'OPEN' | 'LOCKED'; note: string | null; locked: string | null }
export interface Part { title: string; lessons: Step[] }
export interface Certificate { id: string; course: string; issuedOn: string; expiresOn: string | null; state: 'VALID' | 'EXPIRED' | 'WITHDRAWN' }
export interface Home {
  company: string; courses: { id: string; name: string; state: State; progress: number; due: string | null; overdue: boolean; score: string | null; completedOn: string | null; next: string | null }[]
  open: { id: string; name: string; about: string | null; finished: boolean }[]; certificates: Certificate[]; praise: { points: number; badges: { name: string; about: string | null; givenOn: string }[] } | null
}
export type State = 'ACTIVE' | 'DONE' | 'STOPPED'
export interface CourseView {
  id: string; company: string; name: string; about: string | null; learner: string; state: State; progress: number; due: string | null; overdue: boolean; score: string | null; completedOn: string | null; inOrder: boolean; certificate: boolean
  parts: Part[]; missing: string[]; resume: string | null; feedback: { stars: number; text: string | null } | null; later: { stars: number | null; text: string | null } | null; issued: Certificate | null
}
export interface Try { id: string; number: number; state: 'OPEN' | 'WAITING' | 'MARKED'; score: string | null; passed: boolean; submittedAt: string | null }
export interface Work { id: string; number: number; state: 'WAITING' | 'PASSED' | 'AGAIN'; task: string; answer: string | null; files: { id: string; name: string; size: number }[]; most: string; pass: string; points: string | null; feedback: string | null; handedInAt: string; markedAt: string | null }
export interface Choice { id: string; kind: 'CLASSROOM' | 'ONLINE'; when: string; minutes: number; place: string | null; link: string | null; free: number; mine: 'BOOKED' | 'CAME' | 'MISSED' | null; past: boolean }
export type FileNames = Record<string, { name: string; type: string; size: number }>
export interface Said { id: string; who: string; mine: boolean; trainer: boolean; text: string; at: string; answers: Said[] }
export interface LessonData {
  step: Step; active: boolean; blocks: Block[]; files: FileNames; sessions: Choice[]; talk?: boolean; played?: { state: 'OPEN' | 'FAILED' | 'DONE'; score: string | null; seconds: number } | null
  quiz: { questions: number; minutes: number | null; pass: string; attempts: number | null; left: number | null; tries: Try[] } | null
  task: { most: string; pass: string; files: boolean; works: Work[] } | null
}

export interface Answer { choices?: string[] | null; text?: string | null }
export interface Asked { key: string; kind: 'ONE' | 'MANY' | 'SHORT' | 'OPEN'; text: string; points: string; choices: { key: string; text: string }[] }
export interface Sheet { id: string; lesson: string; quiz: string; number: number; state: 'OPEN'; questions: Asked[]; answers: Record<string, Answer>; seq: number; secondsLeft: number | null; pass: string }
export interface Answered extends Omit<Asked, 'points'> { most: string; mine: Answer | null; points: string | null; note: string | null; right: string[] | null; accepted: string[] | null; explanation: string | null }
export interface Result { id: string; lesson: string; quiz: string; number: number; state: 'WAITING' | 'MARKED'; passed: boolean; late: boolean; points: string | null; most: string; score: string | null; pass: string; submittedAt: string; questions: Answered[] }

export const kinds: Record<Kind, { title: string; icon: string }> = {
  PAGE: { title: 'Page', icon: 'i-lucide-file-text' }, QUIZ: { title: 'Quiz', icon: 'i-lucide-list-checks' },
  ASSIGNMENT: { title: 'Assignment', icon: 'i-lucide-file-pen-line' }, SESSION: { title: 'Session', icon: 'i-lucide-calendar-days' }, PRACTICE: { title: 'Practical check', icon: 'i-lucide-clipboard-check' },
  PACKAGE: { title: 'Course package', icon: 'i-lucide-package-open' },
}
export const blockKinds: Record<Block['type'], { title: string; icon: string }> = {
  TEXT: { title: 'Text', icon: 'i-lucide-align-left' }, VIDEO: { title: 'Video', icon: 'i-lucide-video' }, PICTURE: { title: 'Picture', icon: 'i-lucide-image' },
  FILE: { title: 'File', icon: 'i-lucide-paperclip' }, LINK: { title: 'Link', icon: 'i-lucide-link' }, PACKAGE: { title: 'Course package', icon: 'i-lucide-package-open' },
}
export const certificateState = { VALID: 'Valid', EXPIRED: 'Expired', WITHDRAWN: 'Withdrawn' }
