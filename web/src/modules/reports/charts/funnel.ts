export interface Step { name: string; value: number; link: string | null }

/** Adds to every step what already got further. `kept` is the percent of the step before that went on, `share` the percent of the first step. */
export function funnel(steps: Step[]): (Step & { reached: number; kept: number | null; share: number })[] {
  let sum = 0
  const reached = steps.map(() => 0)
  for (let i = steps.length - 1; i >= 0; i--) reached[i] = sum += Math.max(0, steps[i]!.value)
  const first = reached[0] ?? 0
  const percent = (part: number, whole: number) => Math.round((part * 1000) / whole) / 10
  return steps.map((s, i) => ({ ...s, reached: reached[i]!, kept: i && reached[i - 1]! > 0 ? percent(reached[i]!, reached[i - 1]!) : null, share: first > 0 ? percent(reached[i]!, first) : 0 }))
}
