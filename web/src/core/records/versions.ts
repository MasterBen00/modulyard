import { show, type RecordType, type Values } from './types'

export interface Look { values: Values; labels: Record<string, string> }
export interface Difference { field: string; before: string; now: string }

const line = (fields: RecordType['fields'][number]['lines'], l: Values | undefined) =>
  l ? fields.filter((f) => l[f.name] !== null && l[f.name] !== undefined && l[f.name] !== '' && l[f.name] !== false).map((f) => `${f.title}: ${show(f, l[f.name], l[`${f.name}Label`] as string)}`).join(', ') : ''

/** What a person would notice when they lay two versions side by side. Lines are matched by their id, so a moved line is not a change. */
export function differences(type: RecordType, before: Look, now: Look): Difference[] {
  const found: Difference[] = []
  for (const f of type.fields) {
    // The state and figures counted later change by themselves.
    if (['createdAt', 'updatedAt', 'state', 'versionNumber'].includes(f.name)) continue
    if (f.kind !== 'LINES') {
      const [a, b] = [show(f, before.values[f.name], before.labels[f.name]), show(f, now.values[f.name], now.labels[f.name])]
      if (a !== b) found.push({ field: f.title, before: a, now: b })
      continue
    }
    const typed = f.lines.filter((l) => !l.readOnly || l.name === 'amount')
    const [old, next] = [(before.values[f.name] ?? []) as Values[], (now.values[f.name] ?? []) as Values[]]
    for (const id of new Set([...old, ...next].map((l) => l.id))) {
      const [a, b] = [line(typed, old.find((l) => l.id === id)), line(typed, next.find((l) => l.id === id))]
      if (a !== b) found.push({ field: `${f.title}, line ${(next.findIndex((l) => l.id === id) + 1) || old.findIndex((l) => l.id === id) + 1}`, before: a, now: b })
    }
  }
  return found
}
