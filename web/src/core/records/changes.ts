import { formatDate, formatMoment, formatNumber } from '../format'
import type { Field } from './types'

const day = /^\d{4}-\d{2}-\d{2}$/
const moment = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2}(\.\d+)?)?(Z|[+-]\d{2}:?\d{2})$/
const number = /^-?\d+(\.\d+)?$/

/** What a field held before or after a change, written as on the rest of the page. The history names it by its title, with the example we leave out. */
export function changeText(fields: Field[], title: string, value: unknown): string {
  const named = fields.filter((f) => f.title === title || (f.example && title.startsWith(f.title) && title.endsWith(f.example)))
  // Two fields can have the same title. The one that knows how to write this value is the right one.
  return named.map((f) => textIn(f, value)).find((text) => text !== String(value)) ?? textIn(named[0], value)
}

/** Words such as "hidden" stay as they are. */
function textIn(field: Field | undefined, value: unknown): string {
  if (value === null || value === undefined || value === '') return 'empty'
  if (typeof value === 'object') return JSON.stringify(value)
  const text = String(value)
  switch (field?.kind) {
    case 'MOMENT': return moment.test(text) ? formatMoment(text) : text
    case 'DATE': return day.test(text) ? formatDate(text) : text
    // The currency of that day is not known, so nothing is rounded.
    case 'MONEY': case 'DECIMAL': case 'WHOLE_NUMBER': return number.test(text) ? formatNumber(text) : text
    case 'YES_NO': return text === 'true' ? 'Yes' : text === 'false' ? 'No' : text
    case 'CHOICE': return field.choices.find((c) => c.value === text)?.title ?? text
    // Some changes are written down without a field. Nobody types a moment like this by hand.
    case undefined: return moment.test(text) ? formatMoment(text) : day.test(text) ? formatDate(text) : text
    default: return text
  }
}
