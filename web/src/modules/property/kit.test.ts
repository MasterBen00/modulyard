import { expect, test } from 'vitest'
import { periods, type Charge } from './kit'

test('charges of one period stand together, the newest first', () => {
  const charge = (from: string, to: string, amount: string) => ({ from, to, amount }) as Charge
  const found = periods([charge('2026-01-01', '2026-01-31', '100'), charge('2026-02-01', '2026-02-28', '100'), charge('2026-01-01', '2026-01-31', '-40.5')])
  expect(found.map((p) => [p.from, p.to, p.total, p.charges.length])).toEqual([['2026-02-01', '2026-02-28', 100, 1], ['2026-01-01', '2026-01-31', 59.5, 2]])
})
