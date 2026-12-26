import type { Result } from '../reports'

export interface Node { name: string; value: number; top: number; height: number; label: number }
export interface Band { from: string; to: string; value: number; path: string; at: number }

const GAP = 2, LABEL = 7

/** The columns a chart needs: words to group by, and the first amount. */
export function parts(result: Result) {
  const words = result.columns.flatMap((c, i) => (c.kind === 'TEXT' ? [i] : []))
  const money = result.columns.findIndex((c) => c.kind === 'MONEY')
  return { words, amount: money >= 0 ? money : result.columns.findIndex((c) => ['DECIMAL', 'WHOLE_NUMBER'].includes(c.kind)) }
}

/** The largest ones by name, and one for all the others, so nothing is hidden. */
function largest(names: Map<string, number>, most: number) {
  const all = [...names].sort((a, b) => b[1] - a[1])
  return all.length <= most ? all.map(([n]) => n) : all.slice(0, most - 1).map(([n]) => n)
}

function stack(names: string[], totals: Map<string, number>, whole: number): Node[] {
  const free = 100 - GAP * (names.length - 1)
  let at = 0
  const nodes = names.map((name) => {
    const value = totals.get(name)!, height = (value / whole) * free
    const node = { name, value, top: at, height, label: at + height / 2 }
    at += height + GAP
    return node
  })
  // Names never lie on each other: first pushed down, then back up from the bottom.
  nodes.forEach((n, i) => { n.label = Math.max(n.label, i ? nodes[i - 1]!.label + LABEL : LABEL / 2) })
  for (let i = nodes.length - 1; i >= 0; i--) nodes[i]!.label = Math.min(nodes[i]!.label, i === nodes.length - 1 ? 100 - LABEL / 2 : nodes[i + 1]!.label - LABEL)
  return nodes
}

/** How an amount goes from the groups on the left to those on the right, on a field of 100 by 100. Amounts of zero and below cannot flow. */
export function flow(result: Result, most = 8) {
  const { words, amount } = parts(result)
  const empty = { left: [] as Node[], right: [] as Node[], bands: [] as Band[], skipped: 0 }
  if (words.length < 2 || amount < 0) return empty
  const rows = result.rows.filter((r) => r.look === 'NORMAL').map((r) => ({ from: String(r.values[words[0]!] ?? 'None'), to: String(r.values[words[1]!] ?? 'None'), value: Number(r.values[amount] ?? 0) }))
  const good = rows.filter((r) => r.value > 0)
  if (!good.length) return { ...empty, skipped: rows.filter((r) => r.value < 0).length }
  const sum = (key: 'from' | 'to', list: typeof good) => list.reduce((m, r) => m.set(r[key], (m.get(r[key]) ?? 0) + r.value), new Map<string, number>())
  const keepFrom = largest(sum('from', good), most), keepTo = largest(sum('to', good), most)
  const merged = new Map<string, { from: string; to: string; value: number }>()
  for (const r of good) {
    const from = keepFrom.includes(r.from) ? r.from : 'All others', to = keepTo.includes(r.to) ? r.to : 'All others'
    const key = JSON.stringify([from, to])
    merged.set(key, { from, to, value: (merged.get(key)?.value ?? 0) + r.value })
  }
  const list = [...merged.values()]
  const whole = list.reduce((s, r) => s + r.value, 0)
  const order = (names: string[], totals: Map<string, number>) => (totals.has('All others') && !names.includes('All others') ? [...names, 'All others'] : names)
  const fromTotals = sum('from', list), toTotals = sum('to', list)
  const left = stack(order(keepFrom, fromTotals), fromTotals, whole), right = stack(order(keepTo, toTotals), toTotals, whole)
  const used = new Map<Node, number>()
  const bands: Band[] = []
  left.forEach((a, at) => right.forEach((b) => {
    const r = list.find((x) => x.from === a.name && x.to === b.name)
    if (!r) return
    const ha = (r.value / a.value) * a.height, hb = (r.value / b.value) * b.height
    const ya = a.top + (used.get(a) ?? 0), yb = b.top + (used.get(b) ?? 0)
    used.set(a, (used.get(a) ?? 0) + ha)
    used.set(b, (used.get(b) ?? 0) + hb)
    const n = (x: number) => +x.toFixed(2)
    bands.push({ ...r, at, path: `M0 ${n(ya)}C50 ${n(ya)} 50 ${n(yb)} 100 ${n(yb)}V${n(yb + hb)}C50 ${n(yb + hb)} 50 ${n(ya + ha)} 0 ${n(ya + ha)}Z` })
  }))
  return { left, right, bands, skipped: rows.filter((r) => r.value < 0).length }
}

/** A table with a shade for each amount. A report with two groups is turned, so the second one stands on top. */
export function grid(result: Result) {
  const { words, amount } = parts(result)
  const rows = result.rows.filter((r) => r.look === 'NORMAL')
  if (words.length >= 2 && amount >= 0) {
    const tops = [...new Set(rows.map((r) => String(r.values[words[1]!] ?? 'None')))].slice(0, 24)
    const names = [...new Set(rows.map((r) => String(r.values[words[0]!] ?? 'None')))]
    const cells = new Map(rows.map((r) => [JSON.stringify([String(r.values[words[0]!] ?? 'None'), String(r.values[words[1]!] ?? 'None')]), r.values[amount]]))
    return shade(tops.map((title) => ({ title, kind: result.columns[amount]!.kind })), names.map((name) => ({ name, values: tops.map((t) => cells.get(JSON.stringify([name, t])) ?? null) })))
  }
  const all = result.columns.flatMap((c, i) => (['MONEY', 'DECIMAL', 'WHOLE_NUMBER'].includes(c.kind) ? [i] : []))
  // Parts of a hundred cannot share a shade with plain amounts.
  const parted = all.filter((i) => result.columns[i]!.title.endsWith('%'))
  const numbers = parted.length > 1 ? parted : all
  return shade(numbers.map((i) => result.columns[i]!), rows.map((r) => ({ name: String(r.values[0] ?? 'None'), values: numbers.map((i) => r.values[i] ?? null) })))
}

function shade(columns: { title: string; kind: string }[], rows: { name: string; values: unknown[] }[]) {
  const most = Math.max(0, ...rows.flatMap((r) => r.values.map((v) => Number(v ?? 0))))
  return { columns, rows: rows.map((r) => ({ name: r.name, cells: r.values.map((value) => ({ value, share: most > 0 ? Math.max(0, Number(value ?? 0)) / most : 0 })) })) }
}

const plain = (name: string) => name.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/&/g, 'and').replace(/[^a-z]/g, '')

/** The amount of each country, found by its two-letter code or its English name. */
export function byCountry(result: Result, codes: string[]) {
  const { words, amount } = parts(result)
  const names = new Map(codes.map((code) => [plain(new Intl.DisplayNames('en', { type: 'region' }).of(code) ?? code), code]))
  const values = new Map<string, number>()
  let unknown = 0
  if (amount >= 0) for (const r of result.rows) {
    if (r.look !== 'NORMAL') continue
    const texts = words.map((i) => String(r.values[i] ?? '').trim())
    const code = texts.find((t) => /^[A-Za-z]{2}$/.test(t) && codes.includes(t.toUpperCase()))?.toUpperCase() ?? texts.map((t) => names.get(plain(t))).find(Boolean)
    const value = Number(r.values[amount] ?? 0)
    if (code) values.set(code, (values.get(code) ?? 0) + value)
    else unknown += value
  }
  return { values, unknown, kind: result.columns[amount]?.kind ?? 'DECIMAL', title: result.columns[amount]?.title ?? '' }
}
