export interface Waiting { id: string; order: string | null; contact: string | null; date: string | null; urgent: boolean; steps: number; places: string[] }

/** Starts with the most pressing delivery and adds those that need the fewest new places. The list comes in the order of need. */
export function suggest(waiting: Waiting[], most: number): string[] {
  const left = [...waiting]
  const chosen: string[] = []
  const places = new Set<string>()
  while (left.length && chosen.length < most) {
    let best = 0
    if (chosen.length) {
      const extra = left.map((w) => w.places.filter((p) => !places.has(p)).length)
      best = extra.indexOf(Math.min(...extra))
    }
    const [next] = left.splice(best, 1)
    chosen.push(next!.id)
    next!.places.forEach((p) => places.add(p))
  }
  return chosen
}
