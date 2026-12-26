/** Splits a total over sizes the way they were sold, in whole pieces that add up again. */
export function split(total: number, sold: number[]): number[] {
  const all = sold.reduce((a, b) => a + b, 0)
  const exact = sold.map((s) => (all ? (total * s) / all : total / sold.length))
  const whole = exact.map(Math.floor)
  const rest = total - whole.reduce((a, b) => a + b, 0)
  const next = exact.map((e, i) => ({ i, part: e - Math.floor(e) })).sort((a, b) => b.part - a.part || a.i - b.i)
  for (let n = 0; n < rest; n++) whole[next[n % next.length]!.i]!++
  return whole
}

export interface Lay { layers: number; ratio: number[] }

/**
 * Lays of cloth for one colour. A marker holds up to `most` pieces of any sizes next to each other, and up to `high` layers are cut at once.
 * Each lay takes as many layers as give no piece too many. It is a good plan, not proven to be the best.
 */
export function cutPlan(wanted: number[], most: number, high: number): Lay[] {
  const left = wanted.map((w) => Math.max(0, Math.floor(w)))
  const lays: Lay[] = []
  while (left.some((l) => l > 0) && lays.length < 200) {
    let best: { layers: number; ratio: number[]; pieces: number } | null = null
    // Every height that uses up a size is worth a look; the one that cuts the most pieces wins.
    const heights = new Set<number>([high])
    for (const l of left) for (let n = 1; n <= most && l > 0; n++) heights.add(Math.min(high, Math.max(1, Math.floor(l / n))))
    for (const layers of heights) {
      const ratio = left.map(() => 0)
      for (let place = 0; place < most; place++) {
        let pick = -1
        left.forEach((l, i) => { if (l - (ratio[i]! + 1) * layers >= 0 && (pick < 0 || l - ratio[i]! * layers > left[pick]! - ratio[pick]! * layers)) pick = i })
        if (pick < 0) break
        ratio[pick]!++
      }
      const pieces = ratio.reduce((a, b) => a + b, 0) * layers
      if (!best || pieces > best.pieces || (pieces === best.pieces && layers > best.layers)) best = { layers, ratio, pieces }
    }
    if (!best || !best.pieces) break
    best.ratio.forEach((r, i) => { left[i]! -= r * best!.layers })
    lays.push({ layers: best.layers, ratio: best.ratio })
  }
  return lays
}

export interface Station { steps: number[]; people: number; minutes: number }

/**
 * Spreads people over the steps of a line. With fewer people than steps, neighbours are put together so that the longest one is as short as possible.
 * The slowest station decides how much the whole line makes.
 */
export function balance(minutes: number[], people: number) {
  const work = minutes.map((m, i) => ({ m, i })).filter((s) => s.m > 0)
  const total = work.reduce((a, s) => a + s.m, 0)
  if (!work.length || people < 1) return { stations: [] as Station[], perHour: 0, use: 0 }
  let stations: Station[] = work.map((s) => ({ steps: [s.i], people: 1, minutes: s.m }))
  while (stations.length > people) {
    let at = 0
    for (let i = 1; i < stations.length - 1; i++) if (stations[i]!.minutes + stations[i + 1]!.minutes < stations[at]!.minutes + stations[at + 1]!.minutes) at = i
    const [a, b] = [stations[at]!, stations[at + 1]!]
    stations = [...stations.slice(0, at), { steps: [...a.steps, ...b.steps], people: 1, minutes: a.minutes + b.minutes }, ...stations.slice(at + 2)]
  }
  for (let more = people - stations.length; more > 0; more--) stations.reduce((slow, s) => (s.minutes / s.people > slow.minutes / slow.people ? s : slow)).people++
  const cycle = Math.max(...stations.map((s) => s.minutes / s.people))
  return { stations, perHour: 60 / cycle, use: total / (people * cycle) }
}
