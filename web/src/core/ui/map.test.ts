import { describe, expect, it } from 'vitest'
import { across, around, down, latAt, lngAt, scale, tiles, together } from './map'

const dhaka = { lat: 23.8103, lng: 90.4125 }, chattogram = { lat: 22.3569, lng: 91.7832 }

describe('the map', () => {
  it('goes to pixels and back', () => {
    expect(lngAt(across(dhaka.lng, 12), 12)).toBeCloseTo(dhaka.lng, 6)
    expect(latAt(down(dhaka.lat, 12), 12)).toBeCloseTo(dhaka.lat, 6)
    // The known street picture of Dhaka.
    expect([Math.floor(across(dhaka.lng, 10) / 256), Math.floor(down(dhaka.lat, 10) / 256)]).toEqual([769, 442])
  })
  it('shows all of them, as close as it can', () => {
    const m = around([dhaka, chattogram], 800, 500)
    for (const d of [dhaka, chattogram]) {
      expect(Math.abs(across(d.lng, m.zoom) - across(m.lng, m.zoom))).toBeLessThanOrEqual(352)
      expect(Math.abs(down(d.lat, m.zoom) - down(m.lat, m.zoom))).toBeLessThanOrEqual(202)
    }
    expect(m.zoom).toBeGreaterThanOrEqual(7)
    expect(around([dhaka], 800, 500).zoom).toBe(16)
    expect(around([], 800, 500).zoom).toBe(1)
  })
  it('joins those that are too close, and only those', () => {
    const beside = { lat: dhaka.lat + 0.0001, lng: dhaka.lng }
    expect(together([dhaka, beside, chattogram], 8).map((c) => c.dots.length).sort()).toEqual([1, 2])
  })
  it('covers the picture and never leaves the world', () => {
    const found = tiles({ ...dhaka, zoom: 10 }, 800, 500)
    expect(found.some((t) => t.x === 769 && t.y === 442)).toBe(true)
    expect(tiles({ lat: 0, lng: 179, zoom: 2 }, 800, 500).every((t) => t.x >= 0 && t.x < 4 && t.y >= 0 && t.y < 4)).toBe(true)
  })
  it('has a scale that fits', () => {
    expect(scale({ ...dhaka, zoom: 12 }, 800).width).toBeLessThanOrEqual(200)
    // The closest look on a phone.
    const close = scale({ lat: 0, lng: 0, zoom: 18 }, 320)
    expect(close.width).toBeLessThanOrEqual(80)
    expect(close.width).toBeGreaterThan(20)
    expect(close.km).toBeGreaterThan(0)
  })
})
