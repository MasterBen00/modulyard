export interface Want { wanted: number; least: number }

/** Everybody gets the same part of what they want, in whole steps. What the rounding leaves goes to the first ones. */
export function fairly(wants: Want[], free: number, decimals: number): number[] {
  const step = 10 ** decimals
  const total = wants.reduce((sum, w) => sum + w.wanted, 0)
  const part = total ? Math.min(1, free / total) : 0
  const given = wants.map((w) => Math.max(Math.floor(w.wanted * part * step + 1e-6), Math.ceil(w.least * step - 1e-6)))
  let left = Math.floor(free * step + 1e-6) - given.reduce((sum, n) => sum + n, 0)
  // Picked goods can take more than a fair part, so the others give some back, the last ones first.
  for (let i = wants.length - 1; i >= 0 && left < 0; i--) {
    const back = Math.min(-left, given[i]! - Math.ceil(wants[i]!.least * step - 1e-6))
    given[i]! -= back
    left += back
  }
  while (left > 0 && wants.some((w, i) => given[i]! < w.wanted * step - 1e-6)) {
    for (let i = 0; i < wants.length && left > 0; i++) {
      if (given[i]! >= wants[i]!.wanted * step - 1e-6) continue
      given[i]!++
      left--
    }
  }
  return given.map((n) => n / step)
}

/** The first one gets everything they want, then the next. */
export function inOrder(wants: Want[], free: number, decimals: number): number[] {
  const step = 10 ** decimals
  let left = Math.round(free * step) - wants.reduce((sum, w) => sum + Math.round(w.least * step), 0)
  return wants.map((w) => {
    const more = Math.max(0, Math.min(left, Math.round((w.wanted - w.least) * step)))
    left -= more
    return (Math.round(w.least * step) + more) / step
  })
}
