export interface Finding { text: string; link: string; recordId: string | null; followUp: { id: string; assignee: string; dueOn: string | null } | null }
export interface Watched { key: string; module: string; title: string; kind: 'LATE' | 'UNPAID' | 'LOW' | 'UNUSUAL' | 'CHECK'; why: string; count: number; more: boolean; failed: boolean; findings: Finding[] }
export const iconFor = { LATE: 'i-lucide-clock-alert', UNPAID: 'i-lucide-wallet', LOW: 'i-lucide-package-minus', UNUSUAL: 'i-lucide-circle-alert', CHECK: 'i-lucide-search-check' }
export const countOf = (w: Watched) => `${w.count}${w.more ? ' or more' : ''}`
