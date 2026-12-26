import { expect, test } from 'vitest'
import { fresh, kinds, moved, summary, wrongBlocks, type Kind } from './blocks'

test('a new block of every kind starts complete', () => {
  for (const kind of Object.keys(kinds) as Kind[]) {
    const block = fresh(kind)
    expect(block.kind).toBe(kind)
    if (kinds[kind].looks) expect(Object.keys(kinds[kind].looks!)).toContain(block.look)
    expect(summary(block)).toBe('')
  }
})
test('a summary is one short line', () => {
  expect(summary({ ...fresh('TEXT'), text: '**Hello**\n\n# there' })).toBe('Hello there')
  expect(summary({ ...fresh('QUESTIONS'), items: [{ ...fresh('QUESTIONS').items[0]!, title: 'When?' }] })).toBe('When?')
})
test('the blocks with a mistake are found', () => {
  expect([...wrongBlocks({ 'blocks.2.to': 'x', 'blocks.10.items.0.to': 'y', title: 'z' })]).toEqual([2, 10])
})
test('moving keeps everything', () => {
  expect(moved(['a', 'b', 'c'], 0, 2)).toEqual(['b', 'c', 'a'])
  expect(moved(['a', 'b'], 0, 5)).toEqual(['a', 'b'])
})
