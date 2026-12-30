import type { Named } from './kit'

export type Typed = Record<string, string | null>
export interface Question { key: string; label: string; kind?: 'text' | 'long' | 'date' | 'number' | 'email' | 'choice' | 'link'; value?: string; options?: Named[]; to?: string; where?: string; help?: string; required?: boolean; min?: string }
/** What a dialog asks, and what it does with the answers. */
export interface Asking { title: string; text?: string; button: string; bad?: boolean; fields: Question[]; save: (typed: Typed) => Promise<unknown> }
