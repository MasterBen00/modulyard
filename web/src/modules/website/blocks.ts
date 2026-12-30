/** One part of a page. The server checks it and draws it, for the preview and for visitors. */
export interface Item { title: string | null; text: string | null; picture: string | null; about: string | null; to: string | null }
export type Kind = 'HERO' | 'TEXT' | 'PICTURE' | 'COLUMNS' | 'PRODUCTS' | 'CATEGORIES' | 'OFFERS' | 'QUESTIONS' | 'QUOTE' | 'GALLERY' | 'BUTTON' | 'FORM' | 'CONTACT' | 'SLIDES' | 'VIDEO' | 'COUNTDOWN'
export interface Block {
  kind: Kind
  title: string | null
  text: string | null
  picture: string | null
  about: string | null
  button: string | null
  to: string | null
  look: string | null
  category: string | null
  most: number | null
  items: Item[]
  /** When a countdown ends, by the clock of the company, such as 2027-01-05T18:00. */
  until: string | null
}

type Part = 'title' | 'text' | 'picture' | 'button' | 'video' | 'until'
interface About { title: string; icon: string; parts: Part[]; names?: Partial<Record<Part, string>>; looks?: Record<string, string>; items?: { one: string; title: string; text?: string; picture?: boolean; to?: boolean } }

export const kinds: Record<Kind, About> = {
  HERO: { title: 'Big opening', icon: 'i-lucide-panel-top', parts: ['title', 'text', 'picture', 'button'], looks: { CENTER: 'Words in the middle', SIDE: 'Picture beside the words', COVER: 'Words on the picture' } },
  SLIDES: { title: 'Slideshow', icon: 'i-lucide-gallery-horizontal-end', parts: ['title'], looks: { STILL: 'Visitors go on themselves', MOVES: 'Goes on by itself, every 6 seconds' }, items: { one: 'Slide', title: 'Heading', text: 'Text', picture: true, to: true } },
  TEXT: { title: 'Text', icon: 'i-lucide-align-left', parts: ['title', 'text'], looks: { LEFT: 'Left', CENTER: 'In the middle' } },
  PICTURE: { title: 'Picture', icon: 'i-lucide-image', parts: ['picture', 'text'], names: { text: 'Words under the picture' }, looks: { NORMAL: 'As wide as text', WIDE: 'Wide' } },
  VIDEO: { title: 'Video', icon: 'i-lucide-circle-play', parts: ['title', 'text', 'video', 'picture'], names: { picture: 'Picture before it plays' }, looks: { NORMAL: 'As wide as text', WIDE: 'Wide' } },
  COLUMNS: { title: 'Columns', icon: 'i-lucide-columns-3', parts: ['title', 'text'], looks: { CARDS: 'Cards', PLAIN: 'Without a border' }, items: { one: 'Column', title: 'Heading', text: 'Text', picture: true, to: true } },
  PRODUCTS: { title: 'Products', icon: 'i-lucide-shopping-bag', parts: ['title', 'button'], looks: { FEATURED: 'Those marked for the first page', POPULAR: 'What sells best', NEWEST: 'The newest', CATEGORY: 'One category' } },
  CATEGORIES: { title: 'Categories', icon: 'i-lucide-layout-grid', parts: ['title'] },
  OFFERS: { title: 'Plans, bookings or rentals', icon: 'i-lucide-calendar-heart', parts: ['title', 'text'], looks: { PLANS: 'Subscription plans', BOOKINGS: 'What can be booked', RENTALS: 'What can be rented' } },
  COUNTDOWN: { title: 'Countdown', icon: 'i-lucide-timer', parts: ['title', 'text', 'until', 'button'], looks: { NORMAL: 'Plain', BAND: 'On your colour' } },
  QUESTIONS: { title: 'Questions and answers', icon: 'i-lucide-circle-help', parts: ['title'], items: { one: 'Question', title: 'Question', text: 'Answer' } },
  QUOTE: { title: 'Quote', icon: 'i-lucide-quote', parts: ['text', 'title'], names: { text: 'What they said', title: 'Who said it' } },
  GALLERY: { title: 'Pictures', icon: 'i-lucide-images', parts: ['title'], items: { one: 'Picture', title: 'Words under the picture', picture: true } },
  BUTTON: { title: 'Button', icon: 'i-lucide-rectangle-horizontal', parts: ['button'], looks: { CENTER: 'In the middle', LEFT: 'Left' } },
  FORM: { title: 'Contact form', icon: 'i-lucide-mail', parts: ['title', 'text'], items: { one: 'More question', title: 'Question' } },
  CONTACT: { title: 'Address and opening hours', icon: 'i-lucide-map-pin', parts: ['title', 'text'] },
}

export const freshItem = (): Item => ({ title: null, text: null, picture: null, about: null, to: null })
export const fresh = (kind: Kind): Block => ({
  kind, title: null, text: null, picture: null, about: null, button: null, to: null, look: Object.keys(kinds[kind].looks ?? {})[0] ?? null, category: null, most: ['PRODUCTS', 'CATEGORIES'].includes(kind) ? 8 : null,
  items: ['COLUMNS', 'QUESTIONS', 'GALLERY', 'SLIDES'].includes(kind) ? [freshItem(), freshItem(), freshItem()] : [],
  until: null,
})
export const summary = (b: Block) => (b.title || b.text || b.button || b.items.map((x) => x.title).filter(Boolean).join(', ')).replace(/[*#]/g, '').replace(/\s+/g, ' ').slice(0, 80)

/** The numbers of the blocks the server found something wrong with. */
export const wrongBlocks = (fields: Record<string, string>) => new Set(Object.keys(fields).map((f) => /^blocks\.(\d+)\./.exec(f)?.[1]).filter((n) => n !== undefined).map(Number))

/** Moves one thing of a list to another place. */
export function moved<T>(list: T[], from: number, to: number): T[] {
  if (to < 0 || to >= list.length) return list
  const next = [...list]
  next.splice(to, 0, ...next.splice(from, 1))
  return next
}
