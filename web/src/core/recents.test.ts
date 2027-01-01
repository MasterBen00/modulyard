import { beforeEach, expect, test, vi } from 'vitest'
import { forgetRecents, opened, recentsOf } from './recents'

const page = (n: number) => ({ to: `/r/sales.order/${n}`, title: `SO-${n}`, about: 'Sales order' })
beforeEach(forgetRecents)

test('the newest page comes first, and only once', () => {
  opened('a', page(1)); opened('a', page(2)); opened('a', page(1))
  expect(recentsOf('a').map((r) => r.title)).toEqual(['SO-1', 'SO-2'])
})
test('people and companies do not see each other\'s pages', () => {
  opened('a', page(1))
  expect(recentsOf('b')).toEqual([])
})
test('a new name replaces the old one', () => {
  opened('a', page(1)); opened('a', { ...page(1), title: 'Renamed' })
  expect(recentsOf('a').map((r) => r.title)).toEqual(['Renamed'])
})
test('only a dozen are kept, and signing out forgets them', () => {
  for (let n = 0; n < 20; n++) opened('a', page(n))
  expect(recentsOf('a')).toHaveLength(12)
  forgetRecents()
  expect(recentsOf('a')).toEqual([])
  expect(localStorage.getItem('modulyard-recents')).toBeNull()
})
test('a full storage does not stop the list of this visit', () => {
  const full = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new DOMException('full', 'QuotaExceededError') })
  try {
    expect(() => opened('a', page(1))).not.toThrow()
    expect(full).toHaveBeenCalled()
    expect(recentsOf('a').map((r) => r.title)).toEqual(['SO-1'])
  } finally { full.mockRestore() }
})
