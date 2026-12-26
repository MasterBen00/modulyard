// Exact decimal arithmetic on text. It must give what the server gives in com.modulyard.accounting.Sums, or a sale is refused.

interface Decimal { n: bigint; scale: number }

function read(text: string | number): Decimal {
  let t = String(text).trim()
  // The server never writes 1E+2, but a number typed in code may become one.
  if (/e/i.test(t)) t = Number(t).toFixed(10)
  const m = /^(-?)(\d*)\.?(\d*)$/.exec(t)
  if (!m || (!m[2] && !m[3])) return { n: 0n, scale: 0 }
  const n = BigInt((m[2] || '0') + m[3])
  return { n: m[1] ? -n : n, scale: m[3]!.length }
}
function write({ n, scale }: Decimal): string {
  const digits = (n < 0n ? -n : n).toString().padStart(scale + 1, '0')
  const text = scale ? `${digits.slice(0, -scale)}.${digits.slice(-scale)}` : digits
  return n < 0n ? `-${text}` : text
}
const wider = (d: Decimal, scale: number) => d.n * 10n ** BigInt(scale - d.scale)
/** Halves go away from zero. */
function divide(a: bigint, b: bigint): bigint {
  if (b < 0n) [a, b] = [-a, -b]
  const up = ((a < 0n ? -a : a) * 2n + b) / (b * 2n)
  return a < 0n ? -up : up
}
function rounded(d: Decimal, scale: number): Decimal {
  return d.scale <= scale ? { n: wider(d, scale), scale } : { n: divide(d.n, 10n ** BigInt(d.scale - scale)), scale }
}
const times = (a: Decimal, b: Decimal): Decimal => ({ n: a.n * b.n, scale: a.scale + b.scale })
const plus = (a: Decimal, b: Decimal): Decimal => { const scale = Math.max(a.scale, b.scale); return { n: wider(a, scale) + wider(b, scale), scale } }
const minus = (a: Decimal, b: Decimal): Decimal => plus(a, { n: -b.n, scale: b.scale })

type Text = string | number
export const add = (...all: Text[]) => write(all.map(read).reduce(plus, { n: 0n, scale: 0 }))
export const subtract = (a: Text, b: Text) => write(minus(read(a), read(b)))
export const multiply = (a: Text, b: Text) => write(times(read(a), read(b)))
export const compare = (a: Text, b: Text) => { const { n } = minus(read(a), read(b)); return n < 0n ? -1 : n > 0n ? 1 : 0 }
export const isZero = (a: Text) => read(a).n === 0n
export const negate = (a: Text) => { const d = read(a); return write({ n: -d.n, scale: d.scale }) }
export const round = (a: Text, decimals: number) => write(rounded(read(a), decimals))
export const lower = (a: Text, b: Text) => (compare(a, b) <= 0 ? String(a) : String(b))
/** Without zeros at the end: 2.500 becomes 2.5. */
export const short = (a: Text) => { const t = write(read(a)); return t.includes('.') ? t.replace(/\.?0+$/, '') : t }
/** What someone typed, or null when it is not an amount. A comma counts as a point only where it can be nothing else. */
export function typed(text: string): string | null {
  const t = text.replace(/\s/g, '').replace(/^(\d+),(\d{1,2})$/, '$1.$2').replace(/,/g, '')
  return /^-?(\d+\.?\d*|\.\d+)$/.test(t) ? write(read(t)) : null
}

export interface Sums { shown: string; net: string; tax: string }

/** One line of a sale. It is rounded once, and totals add up the rounded lines. */
export function line(quantity: Text, price: Text, discount: Text | null, percent: Text | null, included: boolean, decimals: number): Sums {
  let full = times(read(quantity), read(price))
  if (discount !== null) { const off = times(full, read(discount)); full = minus(full, { n: off.n, scale: off.scale + 2 }) }
  const shown = rounded(full, decimals)
  if (percent === null || read(percent).n === 0n) return { shown: write(shown), net: write(shown), tax: write({ n: 0n, scale: decimals }) }
  const p = read(percent)
  const hundred = { n: p.n + 100n * 10n ** BigInt(p.scale), scale: p.scale }
  const tax = included
    ? { n: divide(shown.n * p.n, hundred.n), scale: decimals }
    : (({ n, scale }) => rounded({ n, scale: scale + 2 }, decimals))(times(shown, p))
  return { shown: write(shown), net: write(included ? minus(shown, tax) : shown), tax: write(tax) }
}

/** The difference that makes a total end on a whole step, such as 1 or 0.05. */
export function rounding(total: Text, step: Text | null): string {
  if (step === null) return '0'
  const t = read(total)
  const s = read(step)
  const scale = Math.max(t.scale, s.scale)
  const whole = wider(s, scale)
  return write({ n: divide(wider(t, scale), whole) * whole - wider(t, scale), scale })
}

/** Amounts a customer may hand over: the exact one, then the next rounder ones. */
export function handedOver(total: string): string[] {
  const all = [total]
  const amount = Number(total)
  for (const step of [5, 10, 20, 50, 100, 200, 500, 1000, 2000, 5000]) {
    const next = Math.ceil(amount / step) * step
    if (next > amount && !all.some((a) => Number(a) === next)) all.push(String(next))
  }
  return all.slice(0, 5)
}
