import type { Field } from './types'

/** One row of a form: a heading or a field. */
export interface Place { heading: string | null; field: string | null; wide: boolean; hidden: boolean }
export interface Row { key: string; heading?: string; field?: Field; wide: boolean }

/** Every field once, in the order the company chose. Fields added later come at the end. */
export function places(fields: Field[], layout: Place[] | null | undefined): Place[] {
  const kept = (layout ?? []).filter((p) => p.heading !== null || fields.some((f) => f.name === p.field))
  const placed = new Set(kept.map((p) => p.field))
  return [...kept, ...fields.filter((f) => !placed.has(f.name)).map((f) => ({ heading: null, field: f.name, wide: false, hidden: false }))]
}

/** What the form shows. A heading with nothing under it is left out. */
export function rows(fields: Field[], layout: Place[] | null | undefined): Row[] {
  const all: Row[] = []
  places(fields, layout).forEach((p, i) => {
    if (p.heading !== null) {
      if (all.at(-1)?.heading) all.pop()
      all.push({ key: `heading ${i}`, heading: p.heading, wide: true })
    } else if (!p.hidden) {
      const field = fields.find((f) => f.name === p.field)!
      all.push({ key: field.name, field, wide: p.wide || field.kind === 'LINES' || field.kind === 'LONG_TEXT' })
    }
  })
  if (all.at(-1)?.heading) all.pop()
  return all
}
