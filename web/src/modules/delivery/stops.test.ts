import { describe, expect, it } from 'vitest'
import { fit, mapApps, overlay, plus, typed } from './stops'
import type { Act, Drive, DriveStop, Stop } from './types'

const stop = (id: string, more: Partial<Stop> = {}): DriveStop => ({
  phone: null, goods: null, instructions: null, proof: 'NONE', codeCheck: '', barcodes: [], cashCollected: '0', failedBecause: null,
  stop: { id, job: `j${id}`, number: id, kind: 'DELIVER', recipient: 'A', address: 'Road 1 & 2', position: 1, state: 'OPEN', window: '', date: '2026-05-01', parcels: 1, weight: null, cashDue: '0', lat: 1, lng: 2, near: false, eta: '', km: '0', arrivedAt: null, finishedAt: null, addedLate: false, warnings: [], ...more },
})
const drive = (): Drive => ({
  me: { id: 'd', name: 'Ann', shareLocation: false }, today: '2026-05-01', company: 'C', currency: 'BDT', reasons: [{ id: 'r', name: 'Nobody at home' }], purse: { driver: 'd', name: 'Ann', collected: '10.50', handedOver: '0', held: '10.50', since: null }, cash: [], locationDays: 14,
  routes: [{ id: 'route', number: 'RTE-1', date: '2026-05-01', state: 'PLANNED', startTime: '09:00', vehicle: null, acceptedAt: null, startedAt: null, end: '', km: '0', warnings: [], checkPoints: [], checked: false, stops: [stop('1'), stop('2'), stop('3')] }],
})
const act = (kind: Act['kind'], more: Partial<Act> = {}): Act => ({ key: 'k', kind, at: '2026-05-01T09:00:00Z', ...more })

describe('work that was not sent yet', () => {
  it('shows a whole route done without a connection', () => {
    const before = drive()
    const after = overlay(before, [act('START', { routeId: 'route' }), act('ARRIVE', { stopId: '1' }), act('DONE', { stopId: '1', cash: '99.75' }), act('FAILED', { stopId: '2', reasonId: 'r' }), act('END', { routeId: 'route' })])
    const route = after.routes[0]!
    expect(route.state).toBe('DONE')
    expect(route.stops.map((s) => s.stop.state)).toEqual(['DONE', 'FAILED'])
    expect(route.stops[1]!.failedBecause).toBe('Nobody at home')
    expect(after.purse!.held).toBe('110.25')
    expect(before).toEqual(drive())
  })
  it('counts a stop once when the server knows it already', () => {
    const known = drive()
    known.routes[0]!.stops[0]!.stop.state = 'DONE'
    expect(overlay(known, [act('DONE', { stopId: '1', cash: '5' })]).purse!.held).toBe('10.50')
  })
  it('passes over stops that were taken away', () => {
    expect(overlay(drive(), [act('DONE', { stopId: 'gone', cash: '5' })]).purse!.held).toBe('10.50')
  })
})

it('adds money exactly', () => {
  expect(plus('0.1', '0.2')).toBe('0.3')
  expect(plus('9007199254740993', '0.01')).toBe('9007199254740993.01')
  expect(plus('1.5', '-2')).toBe('-0.5')
  expect(plus('10', '5')).toBe('15')
})
it('reads typed amounts', () => {
  expect(typed('1,250.50')).toBe('1250.50')
  expect(['', '-1', 'abc', '1.2.3'].map(typed)).toEqual([null, null, null, null])
})

describe('the map', () => {
  it('keeps every place inside, and north up', () => {
    const dots = [{ lat: 23.7, lng: 90.3 }, { lat: 23.9, lng: 90.5 }, { lat: 23.8, lng: 90.35 }]
    const v = fit(dots, 600, 400)
    for (const d of dots) {
      expect(v.x(d)).toBeGreaterThanOrEqual(35.9)
      expect(v.x(d)).toBeLessThanOrEqual(564.1)
      expect(v.y(d)).toBeGreaterThanOrEqual(35.9)
      expect(v.y(d)).toBeLessThanOrEqual(364.1)
    }
    expect(v.y(dots[1]!)).toBeLessThan(v.y(dots[0]!))
    expect(v.scale.km).toBe(10)
  })
  it('works with one place and with none', () => {
    expect(fit([{ lat: 5, lng: 5 }], 600, 400).x({ lat: 5, lng: 5 })).toBe(300)
    expect(fit([], 600, 400).scale.width).toBeGreaterThan(0)
  })
})

it('gives map apps the exact place, or the address when the place is a guess', () => {
  expect(mapApps.google.to(stop('1').stop)).toContain('destination=1%2C2')
  expect(mapApps.google.to(stop('1', { near: true }).stop)).toContain('Road%201%20%26%202')
  expect(mapApps.phone.to(stop('1', { lat: null, lng: null }).stop)).toBe('geo:0,0?q=Road%201%20%26%202')
})
