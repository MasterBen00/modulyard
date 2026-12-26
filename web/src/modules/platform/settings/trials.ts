export interface Line { key: string; module: string; title: string; about: string; kind: string; better: 'MORE' | 'LESS' | 'NEITHER'; real: string | null; copy: string | null }

/** How much the copy differs, and whether that is good. Null when there is nothing to compare. */
export function difference(line: Line): { amount: number; good: boolean | null } | null {
  if (line.real === null || line.copy === null) return null
  const amount = Number(line.copy) - Number(line.real)
  return { amount, good: amount === 0 || !['MORE', 'LESS'].includes(line.better) ? null : line.better === 'MORE' === amount > 0 }
}
export const differs = (line: Line) => line.real === null || line.copy === null ? line.real !== line.copy : Number(line.real) !== Number(line.copy)
