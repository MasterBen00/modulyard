import { expect, it } from 'vitest'
import { headingOf } from './types'

it('leaves the hints of a form out of a list', () => {
  const said = (title: string) => headingOf({ title })
  expect(said('Name. Left empty, that of the contact')).toBe('Name')
  expect(said('Colour, such as blue')).toBe('Colour')
  expect(said('Contact, who pays')).toBe('Contact, who pays')
  expect(said('No. of rooms')).toBe('No. of rooms')
})
