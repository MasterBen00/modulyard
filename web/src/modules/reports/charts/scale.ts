/** Round numbers for an axis that covers all values and always includes zero. */
export function ticks(values: number[], about = 4): number[] {
  const low = Math.min(0, ...values)
  const high = Math.max(0, ...values)
  if (low === high) return [0, 1]
  const rough = (high - low) / about
  const power = 10 ** Math.floor(Math.log10(rough))
  const step = [1, 2, 2.5, 5, 10].map((n) => n * power).find((n) => n >= rough * 0.999)!
  const list: number[] = []
  for (let i = Math.floor(low / step + 1e-9); i * step < high + step * 0.999; i++) list.push(Number((i * step).toPrecision(12)))
  return list
}

/** Which labels under the axis fit, always with the last one. */
export function fitting(count: number, width: number, each: number): Set<number> {
  const every = Math.max(1, Math.ceil(count / Math.max(1, Math.floor(width / each))))
  return new Set(Array.from({ length: count }, (_, i) => i).filter((i) => (count - 1 - i) % every === 0))
}
