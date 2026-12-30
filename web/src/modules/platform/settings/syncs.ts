export interface Rule { field: string; from: string | null; fixed: string | null; words: Record<string, string> | null }
export interface Condition { from: string; way: string; value: string | null }
export const ways: [string, string][] = [['is', 'is'], ['not', 'is not'], ['contains', 'contains'], ['more', 'is more than'], ['less', 'is less than'], ['filled', 'is filled in'], ['empty', 'is empty']]
export interface Run { id: string; status: 'running' | 'done' | 'failed'; added: number; changed: number; same: number; failed: number; leftOut: number; gone: number; error: string | null; startedAt: string; finishedAt: string | null; reconciled: boolean; replayCount: number | null }
export interface Sync { conditions: Condition[]; theirsWin: boolean; gone: 'keep' | 'archive'; id: string; connectionId: string; service: string; feed: string; feedTitle: string; recordType: string; mapping: Rule[]; matchField: string | null; everyMinutes: number | null; nextAt: string | null; version: number; last: Run | null; failed: number }
export interface Item { id: string; outsideId: string; recordId: string | null; status: string; error: string | null; kept: string[]; syncedAt: string | null }
export interface SyncHealth { work: 'idle' | 'queued' | 'retrying' | 'running' | 'job_missing'; nextAttemptAt: string | null; scheduleOverdue: boolean; lastCleanAt: string | null }

export const often: [number | null, string][] = [[null, 'Only when I ask'], [15, 'Every 15 minutes'], [60, 'Every hour'], [360, 'Every 6 hours'], [1440, 'Every day'], [10080, 'Every week']]
export const sum = (r: Run) => [r.added && `${r.added} added`, r.changed && `${r.changed} changed`, r.failed && `${r.failed} with a problem`, r.leftOut && `${r.leftOut} left out`, r.gone && `${r.gone} no longer in the list`].filter(Boolean).join(', ') || 'Nothing changed'
