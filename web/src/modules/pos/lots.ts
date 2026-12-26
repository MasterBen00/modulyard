import * as money from './money'
import type { Item, Line } from './types'

/** Something with a batch or serial number, and how many of it are free here. */
export interface Lot { itemId: string; number: string; expiresOn: string | null; free: string }

/** What somebody typed or scanned, each number once. */
export const split = (text: string) => [...new Map(text.split(/[\n,;]+/).map((x) => x.trim()).filter(Boolean).map((x) => [x.toLowerCase(), x])).values()]

/** How many of the item's own unit are on this line. */
export const pieces = (line: Pick<Line, 'quantity' | 'unitId'>, item: Item | undefined) => money.short(money.multiply(line.quantity.replace('-', ''), item?.units.find((u) => u.id === line.unitId)?.quantity ?? '1'))

/** What is still missing before this line can be paid, or ''. */
export function lotProblem(line: Pick<Line, 'quantity' | 'unitId' | 'returnsLine'>, item: Item | undefined, lots: string[]): string {
  if (!item?.tracking) return ''
  if (item.tracking === 'BATCH') return lots.length > 1 ? 'Use one line for each batch.' : line.returnsLine && !lots.length ? 'Enter the batch that comes back.' : ''
  const many = pieces(line, item)
  return money.compare(many, lots.length) ? `Enter ${many === '1' ? 'the serial number' : `${many} serial numbers`}${lots.length ? `. There ${lots.length === 1 ? 'is' : 'are'} ${lots.length}` : ''}.` : ''
}

/** The note of a line on paper, with its numbers. */
export const lineNote = (line: { note?: string | null; lots?: string[] | null }) => [line.note, line.lots?.length ? `No. ${line.lots.join(', ')}` : null].filter(Boolean).join(', ') || null
