export interface Work {
  id: string; at: string; kind: 'REQUEST' | 'JOB'; name: string; result: string; good: boolean; ms: number; queryMs: number; queryCount: number
  queries: { sql: string; times: number; ms: number; rows: number }[]
  checks: { permission: string; allowed: boolean; times: number }[]
  events: string[]
}

/** What somebody could do better here, if anything. */
export function hint(work: Work): string {
  // Setting who acts is a query of its own in every transaction, and cannot be saved.
  const most = Math.max(0, ...work.queries.filter((q) => !/set_config/i.test(q.sql)).map((q) => q.times))
  if (most >= 10) return `One query ran ${most} times. Ask for all rows at once.`
  if (work.ms >= 300 && work.queryMs > work.ms / 2) return 'Most of the time went to the database. Look at the slowest query, and whether it needs an index.'
  return ''
}
