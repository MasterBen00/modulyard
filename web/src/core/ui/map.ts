/** The sums of a street map: the whole world is a square of 256 pixels that doubles with every step closer. */
export interface Dot { lat: number; lng: number }
export interface Middle extends Dot { zoom: number }
const TILE = 256
export const CLOSEST = 18

export const across = (lng: number, zoom: number) => ((lng + 180) / 360) * TILE * 2 ** zoom
export function down(lat: number, zoom: number) {
  // The map ends before the poles.
  const s = Math.sin((Math.max(-85.05, Math.min(85.05, lat)) * Math.PI) / 180)
  return (0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * TILE * 2 ** zoom
}
export const lngAt = (x: number, zoom: number) => (x / (TILE * 2 ** zoom)) * 360 - 180
export function latAt(y: number, zoom: number) {
  const n = Math.PI - (2 * Math.PI * y) / (TILE * 2 ** zoom)
  return (180 / Math.PI) * Math.atan(Math.sinh(n))
}

/** The closest look that shows all of them. */
export function around(dots: Dot[], width: number, height: number, edge = 48): Middle {
  if (!dots.length) return { lat: 0, lng: 0, zoom: 1 }
  const lats = dots.map((d) => d.lat), lngs = dots.map((d) => d.lng)
  const [north, south, west, east] = [Math.max(...lats), Math.min(...lats), Math.min(...lngs), Math.max(...lngs)]
  let zoom = 16
  while (zoom > 1 && (across(east, zoom) - across(west, zoom) > width - 2 * edge || down(south, zoom) - down(north, zoom) > height - 2 * edge)) zoom--
  return { lat: latAt((down(north, zoom) + down(south, zoom)) / 2, zoom), lng: (west + east) / 2, zoom }
}

/** Those that would lie on each other become one with a number. */
export function together<T extends Dot>(dots: T[], zoom: number, near = 34): { x: number; y: number; dots: T[] }[] {
  const cells = new Map<string, { x: number; y: number; dots: T[] }>()
  for (const d of dots) {
    const x = across(d.lng, zoom), y = down(d.lat, zoom)
    const key = `${Math.floor(x / near)} ${Math.floor(y / near)}`
    const cell = cells.get(key)
    if (cell) cell.dots.push(d)
    else cells.set(key, { x, y, dots: [d] })
  }
  return [...cells.values()].map((c) => (c.dots.length === 1 ? c : { ...c, x: c.dots.reduce((s, d) => s + across(d.lng, zoom), 0) / c.dots.length, y: c.dots.reduce((s, d) => s + down(d.lat, zoom), 0) / c.dots.length }))
}

/** The pictures of streets that cover this part. */
export function tiles(middle: Middle, width: number, height: number) {
  const left = across(middle.lng, middle.zoom) - width / 2, top = down(middle.lat, middle.zoom) - height / 2, count = 2 ** middle.zoom
  const found: { key: string; x: number; y: number; left: number; top: number }[] = []
  for (let y = Math.max(0, Math.floor(top / TILE)); y <= Math.min(count - 1, Math.floor((top + height) / TILE)); y++)
    for (let x = Math.floor(left / TILE); x <= Math.floor((left + width) / TILE); x++)
      found.push({ key: `${middle.zoom}/${x}/${y}`, x: ((x % count) + count) % count, y, left: x * TILE - left, top: y * TILE - top })
  return found
}

/** A round number of km, and how wide it is here. */
export function scale(middle: Middle, width: number) {
  const perKm = (TILE * 2 ** middle.zoom) / (40075 * Math.max(Math.cos((middle.lat * Math.PI) / 180), 0.05))
  const km = [0.005, 0.01, 0.02, 0.05, 0.1, 0.2, 0.5, 1, 2, 5, 10, 20, 50, 100, 200, 500, 1000, 2000].filter((k) => k * perKm <= width / 4).at(-1) ?? 0.005
  return { km, width: km * perKm }
}
