import { expect, test } from 'vitest'
import { inWords, status, there, week, type Clock } from './clock'

const clock = (more: Partial<Clock>): Clock => ({ kind: 'SOLUTION', plan: 'Standard', zone: 'Asia/Dhaka', targetMinutes: 240, usedMinutes: 120, leftMinutes: 120, startedAt: '', dueAt: '', paused: false, stoppedAt: null, met: null, hours: [], parts: [], ...more })

test('says working time in words', () => {
  expect([0, 1, 60, 125, 1439, -61].map(inWords)).toEqual(['0 minutes', '1 minute', '1 hour', '2 hours 5 minutes', '23 hours', '1 hour 1 minute'])
})
test('says how a target stands', () => {
  expect(status(clock({}))).toEqual({ text: 'Due in 2 hours', look: 'plain' })
  expect(status(clock({ leftMinutes: 60 })).look).toBe('soon')
  expect(status(clock({ leftMinutes: -5 })).text).toBe('Late by 5 minutes')
  expect(status(clock({ paused: true })).text).toBe('Paused, 2 hours left')
  expect(status(clock({ stoppedAt: 'x', met: true })).text).toBe('Kept, in 2 hours')
  expect(status(clock({ stoppedAt: 'x', met: false })).look).toBe('bad')
  expect(status(clock({ stoppedAt: 'x' })).text).toBe('Stopped without a result')
})
test('shows a moment where the hours count, and days with the same hours together', () => {
  expect(there('2026-12-31T19:30:00Z', 'Asia/Dhaka')).toMatch(/1 Jan.*01:30/)
  expect(week([{ day: 'MONDAY', from: '09:00', to: '12:00' }, { day: 'MONDAY', from: '13:00', to: '17:00' }, { day: 'TUESDAY', from: '09:00', to: '17:00' }, { day: 'WEDNESDAY', from: '09:00', to: '17:00' }]))
    .toEqual(['Mon: 09:00 to 12:00, 13:00 to 17:00', 'Tue, Wed: 09:00 to 17:00'])
})
