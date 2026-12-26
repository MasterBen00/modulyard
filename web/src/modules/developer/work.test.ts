import { expect, test } from 'vitest'
import { hint, type Work } from './work'

const work = (more: Partial<Work>): Work => ({ id: '1', at: '', kind: 'REQUEST', name: '', result: '200', good: true, ms: 20, queryMs: 5, queryCount: 1, queries: [], checks: [], events: [], ...more })
const query = (sql: string, times: number) => ({ sql, times, ms: 1, rows: 1 })

test('says what could be better, and nothing when all is well', () => {
  expect(hint(work({ queries: [query('SELECT 1', 3), query("SELECT set_config('a', 'b', true)", 40)] }))).toBe('')
  expect(hint(work({ queries: [query('SELECT 1', 12)] }))).toContain('ran 12 times')
  expect(hint(work({ ms: 500, queryMs: 400 }))).toContain('needs an index')
  expect(hint(work({ ms: 500, queryMs: 100 }))).toBe('')
})
