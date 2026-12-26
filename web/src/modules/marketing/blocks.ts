/** One part of an email or form page. The server checks it and turns it into the real mail. */
export interface Block {
  type: 'HEADING' | 'TEXT' | 'IMAGE' | 'BUTTON' | 'COLUMNS' | 'DIVIDER' | 'SPACE'
  text?: string | null
  align?: 'LEFT' | 'CENTER' | null
  size?: 'SMALL' | 'MEDIUM' | 'LARGE' | null
  picture?: string | null
  src?: string | null
  alt?: string | null
  link?: string | null
  left?: Block[] | null
  right?: Block[] | null
}
export interface Content { subject: string; preview: string; blocks: Block[] }
export interface Issue { stop: boolean; text: string; letter: string | null; block: string | null }

export const kinds: Record<Block['type'], { title: string; icon: string }> = {
  HEADING: { title: 'Heading', icon: 'i-lucide-heading' },
  TEXT: { title: 'Text', icon: 'i-lucide-align-left' },
  IMAGE: { title: 'Picture', icon: 'i-lucide-image' },
  BUTTON: { title: 'Button', icon: 'i-lucide-rectangle-horizontal' },
  COLUMNS: { title: 'Two columns', icon: 'i-lucide-columns-2' },
  DIVIDER: { title: 'Line', icon: 'i-lucide-minus' },
  SPACE: { title: 'Space', icon: 'i-lucide-move-vertical' },
}

export const personal = [
  { title: 'First name', text: '{first_name|there}' }, { title: 'Full name', text: '{name}' }, { title: 'Organisation', text: '{organisation|your company}' },
  { title: 'Job title', text: '{job_title|colleague}' }, { title: 'Town or city', text: '{city|your town}' }, { title: 'Our company name', text: '{company}' },
]

export const fresh = (type: Block['type']): Block => ({ type, align: 'LEFT', size: 'MEDIUM', ...(type === 'COLUMNS' ? { left: [{ type: 'TEXT', text: '' }], right: [{ type: 'TEXT', text: '' }] } : {}) })

export const summary = (b: Block): string => (b.type === 'COLUMNS' ? [...(b.left ?? []), ...(b.right ?? [])].map(summary).filter(Boolean).join(' · ') : b.type === 'IMAGE' ? b.alt ?? '' : b.text ?? '').replace(/\s+/g, ' ').slice(0, 80)

/** Moves one item of a list to another place. */
export function moved<T>(list: T[], from: number, to: number): T[] {
  if (to < 0 || to >= list.length) return list
  const next = [...list]
  next.splice(to, 0, ...next.splice(from, 1))
  return next
}

export const isLink = (url: string) => /^https?:\/\/[^\s"<>\\^`{}|]+$/i.test(url) || /^mailto:[^\s"<>?&]+$/i.test(url)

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
