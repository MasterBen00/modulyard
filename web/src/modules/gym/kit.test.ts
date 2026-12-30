import { describe, expect, it } from 'vitest'
import { another, blockOf, clock, readTime, reached, setText, setsOf, weeksOf, type Goal, type Task } from './kit'

const task = { exercise: 'e', name: 'Squat', kind: 'WEIGHT', sets: 2, weight: '42.50' } as Task
const goal = (first: string, target: string, now: string) => ({ first, target, now, state: 'OPEN' }) as Goal

describe('gym', () => {
  it('reads times', () => {
    expect(['90', '1:30', '1:00:05', ''].map(readTime)).toEqual([90, 90, 3605, null])
    expect(readTime('soon')).toBeUndefined()
    expect(clock(95)).toBe('1:35')
  })
  it('sends only sets that were done', () => {
    const b = blockOf(task)
    expect(b.rows[0]!.weight).toBe('42.5')
    expect(setsOf([b])).toHaveProperty('problem')
    b.rows[0]!.reps = '10'
    b.rows.push(another(b))
    expect(setsOf([b])).toEqual({ sets: [{ exercise: 'e', weight: '42.5', reps: 10, seconds: null, distance: null, warmUp: false }] })
    b.rows[0]!.weight = 'heavy'
    expect(setsOf([b])).toEqual({ problem: 'Look at the numbers of Squat.' })
  })
  it('knows how far a goal is, up or down', () => {
    expect(reached(goal('80', '70', '75'))).toBe(50)
    expect(reached(goal('40', '60', '45'))).toBe(25)
    expect(reached(goal('80', '70', '85'))).toBe(0)
  })
  it('writes a set and shows weeks from Monday', () => {
    expect(setText({ weight: '40.00', reps: 8, seconds: null, distance: null }, 'kg')).toBe('40 kg x 8')
    expect(setText({ weight: null, reps: null, seconds: 600, distance: '2.5' }, 'kg')).toBe('2.5 km in 10:00')
    const weeks = weeksOf(['2026-12-28'], '2026-12-30', 2)
    expect(weeks[1]!.map((d) => d.here)).toEqual([true, false, false, false, false, false, false])
    expect(weeks[1]![3]!.later).toBe(true)
  })
})
