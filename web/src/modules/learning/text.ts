export const isLink = (url: string) => /^https?:\/\/[^\s"<>\\^`{}|]+$/i.test(url)

export interface Piece { text: string; bold?: boolean; link?: string }
/** Reads **bold** and [words](link). Anything else stays plain text, so nothing typed can become a tag. */
export function pieces(text: string): Piece[] {
  const found: Piece[] = []
  let at = 0
  for (const m of text.matchAll(/\[([^[\]]+)\]\(([^()\s]+)\)|\*\*([^*]+)\*\*/g)) {
    if (m.index > at) found.push({ text: text.slice(at, m.index) })
    found.push(m[3] ? { text: m[3], bold: true } : isLink(m[2]!) ? { text: m[1]!, link: m[2]! } : { text: m[1]! })
    at = m.index + m[0].length
  }
  if (at < text.length) found.push({ text: text.slice(at) })
  return found
}

export interface Part { kind: 'heading' | 'words' | 'list' | 'steps'; lines: string[] }
/** Reads "## heading", "- item" and "1. item" at the start of a line. Other lines that follow each other are one paragraph. */
export function parts(text: string): Part[] {
  const found: Part[] = []
  let going: Part | undefined
  for (const line of text.replace(/\r\n/g, '\n').split('\n')) {
    const m = /^(?:(##)|([-*])|(\d+)[.)])\s+(.+)$/.exec(line)
    const kind = !m ? 'words' : m[1] ? 'heading' : m[2] ? 'list' : 'steps'
    if (!line.trim()) going = undefined
    else if (going && going.kind === kind && kind !== 'heading') going.lines.push(m ? m[4]! : line)
    else found.push((going = { kind, lines: [m ? m[4]! : line] }))
  }
  return found
}

/** 75 becomes 1:15, and 3700 becomes 1:01:40. */
export function clock(seconds: number): string {
  const s = Math.max(0, Math.ceil(seconds))
  const two = (n: number) => String(n).padStart(2, '0')
  return s >= 3600 ? `${Math.floor(s / 3600)}:${two(Math.floor(s / 60) % 60)}:${two(s % 60)}` : `${Math.floor(s / 60)}:${two(s % 60)}`
}

export const size = (bytes: number) => (bytes < 1024 * 1024 ? `${Math.max(1, Math.round(bytes / 1024))} KB` : `${(bytes / 1024 / 1024).toFixed(bytes < 10 * 1024 * 1024 ? 1 : 0)} MB`)
export const count = (n: number, one: string, many = `${one}s`) => `${n} ${n === 1 ? one : many}`

/** A new id. Not randomUUID, which a browser only has on a page with https. */
export function newKey(): string {
  const b = crypto.getRandomValues(new Uint8Array(16))
  b[6] = (b[6]! & 0x0f) | 0x40
  b[8] = (b[8]! & 0x3f) | 0x80
  const hex = [...b].map((x) => x.toString(16).padStart(2, '0')).join('')
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
}
