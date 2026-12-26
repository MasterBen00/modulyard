export interface Piece { text: string; bold?: boolean; to?: string }
export type Block = { kind: 'text'; lines: Piece[][] } | { kind: 'list'; items: Piece[][] } | { kind: 'table'; head: Piece[][]; rows: Piece[][][] }

/** Only places inside the app. Any other address is shown as plain words, so a text from outside cannot lead people away. */
const inside = (to: string) => /^\/(r|reports)\/[\w.~%?=&/-]+$/.test(to)

export function pieces(text: string): Piece[] {
  const found: Piece[] = []
  let at = 0
  for (const m of text.matchAll(/\[([^\]]+)\]\(([^)\s]+)\)|\*\*([^*]+)\*\*/g)) {
    if (m.index > at) found.push({ text: text.slice(at, m.index) })
    if (m[3] !== undefined) found.push(...pieces(m[3]).map((p) => ({ ...p, bold: true })))
    else found.push(inside(m[2]!) ? { text: m[1]!, to: m[2]! } : { text: m[1]! })
    at = m.index + m[0].length
  }
  if (at < text.length) found.push({ text: text.slice(at) })
  return found
}

const cells = (line: string) => line.trim().replace(/^\||\|$/g, '').split('|').map((c) => pieces(c.trim()))

/** Reads the few signs the helper may write with: lists, bold words, links and small tables. */
export function blocks(answer: string): Block[] {
  const all: Block[] = []
  let last: Block | null = null
  for (const line of answer.split('\n')) {
    const item = /^\s*(?:[-*•]|\d+[.)])\s+(.*)$/.exec(line)
    const row = /^\s*\|.*\|\s*$/.test(line)
    if (!line.trim()) last = null
    else if (row) {
      if (last?.kind !== 'table') all.push((last = { kind: 'table', head: cells(line), rows: [] }))
      else if (!/^[\s|:-]+$/.test(line)) last.rows.push(cells(line))
    } else if (item) {
      if (last?.kind !== 'list') all.push((last = { kind: 'list', items: [] }))
      last.items.push(pieces(item[1]!))
    } else {
      const words = pieces(line.replace(/^#+\s+/, ''))
      if (last?.kind !== 'text') all.push((last = { kind: 'text', lines: [] }))
      last.lines.push(words)
    }
  }
  return all
}
