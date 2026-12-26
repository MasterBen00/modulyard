import { expect, test } from 'vitest'
import { blocks, pieces } from './answer'

test('links lead only to places in the app', () => {
  expect(pieces('See [Ms Lee](/r/contacts.contact/1) and [this](https://bad.example) or [that](//bad.example), [x](javascript:alert)')).toEqual([
    { text: 'See ' }, { text: 'Ms Lee', to: '/r/contacts.contact/1' }, { text: ' and ' }, { text: 'this' }, { text: ' or ' }, { text: 'that' }, { text: ', ' }, { text: 'x' }])
  expect(pieces('**Owed: [INV-1](/r/accounting.invoice/2)** today')).toEqual([{ text: 'Owed: ', bold: true }, { text: 'INV-1', to: '/r/accounting.invoice/2', bold: true }, { text: ' today' }])
})

test('lists, tables and lines are told apart', () => {
  expect(blocks('Two are late.\n\n- One\n- **Two**\n\n| Name | Owes |\n|---|--:|\n| A | 5 |\n\n<b>Done</b>')).toEqual([
    { kind: 'text', lines: [[{ text: 'Two are late.' }]] },
    { kind: 'list', items: [[{ text: 'One' }], [{ text: 'Two', bold: true }]] },
    { kind: 'table', head: [[{ text: 'Name' }], [{ text: 'Owes' }]], rows: [[[{ text: 'A' }], [{ text: '5' }]]] },
    { kind: 'text', lines: [[{ text: '<b>Done</b>' }]] },
  ])
})
