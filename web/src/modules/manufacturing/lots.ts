export interface Material { id: string; item: string; name: string; unit: string; tracking: string; quantity: string; used: string; reserved: string; free: string; missing: string; step: number; taken: string; lots: string[]; held: string; expired: string; incoming: string }

/** Numbers that somebody typed or scanned, one on each line or with commas between them. */
export const readLots = (text: string) => [...new Set(text.split(/[\n,;]+/).map((l) => l.trim()).filter(Boolean))]

/** The next numbers after this one: SN-009 gives SN-010, SN-011. Empty when it does not end in digits. */
export function following(first: string, count: number): string[] {
  const digits = /\d+$/.exec(first.trim())
  if (!digits || digits[0].length > 15) return []
  const before = first.trim().slice(0, digits.index)
  return Array.from({ length: count }, (_, i) => before + String(Number(digits[0]) + i).padStart(digits[0].length, '0'))
}

/** How long somebody has been working, such as 1:05. */
export function clock(since: string, now: number): string {
  const minutes = Math.max(0, Math.floor((now - Date.parse(since)) / 60_000))
  return `${Math.floor(minutes / 60)}:${String(minutes % 60).padStart(2, '0')}`
}
