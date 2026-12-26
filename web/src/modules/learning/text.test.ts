import { describe, expect, it } from 'vitest'
import { clock, newKey, parts, pieces } from './text'

describe('text of a lesson', () => {
  it('reads a few marks and leaves the rest as it is', () => {
    expect(pieces('A **strong** [site](https://a.example) <b>x</b>')).toEqual([{ text: 'A ' }, { text: 'strong', bold: true }, { text: ' ' }, { text: 'site', link: 'https://a.example' }, { text: ' <b>x</b>' }])
  })
  it('never makes a link of something that runs', () => {
    expect(pieces('[click](javascript:alert`1`)')).toEqual([{ text: 'click' }])
    expect(pieces('[click](data:text/html,x)').some((p) => p.link)).toBe(false)
  })
  it('groups lines into headings, paragraphs and lists', () => {
    expect(parts('## Title\nOne\nTwo\n\nThree\n- a\n- b\n1. c\n2. d\n#5 is a number')).toEqual([
      { kind: 'heading', lines: ['Title'] }, { kind: 'words', lines: ['One', 'Two'] }, { kind: 'words', lines: ['Three'] }, { kind: 'list', lines: ['a', 'b'] }, { kind: 'steps', lines: ['c', 'd'] }, { kind: 'words', lines: ['#5 is a number'] },
    ])
  })
})

it('shows time as a clock', () => {
  expect([0, 9.2, 75, 3700, -4].map(clock)).toEqual(['0:00', '0:10', '1:15', '1:01:40', '0:00'])
})

it('makes keys the server accepts', () => {
  expect(newKey()).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
  expect(newKey()).not.toBe(newKey())
})
