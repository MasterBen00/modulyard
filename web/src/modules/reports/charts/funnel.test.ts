import { expect, test } from 'vitest'
import { funnel } from './funnel'

test('every step counts what got further', () => {
  const steps = funnel([{ name: 'New', value: 5, link: null }, { name: 'Offer', value: 3, link: null }, { name: 'Won', value: 2, link: null }])
  expect(steps.map((s) => [s.reached, s.kept, s.share])).toEqual([[10, null, 100], [5, 50, 50], [2, 40, 20]])
})

test('nothing at all gives no percent', () => {
  expect(funnel([{ name: 'New', value: 0, link: null }, { name: 'Won', value: 0, link: null }]).map((s) => [s.kept, s.share])).toEqual([[null, 0], [null, 0]])
})
