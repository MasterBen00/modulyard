/** Ready-made ways to arrange the website. Choosing one also sets the colour, letters and corners that suit it. */
export interface Design { id: string; title: string; about: string; color: string; font: string; headings: string | null; corners: string }

export const designs: Design[] = [
  { id: 'CLEAN', title: 'Clean', about: 'Simple and light. Suits everything.', color: '#0b6cff', font: 'MODERN', headings: null, corners: 'SOFT' },
  { id: 'FASHION', title: 'Fashion', about: 'Tall pictures and much air.', color: '#16181b', font: 'MODERN', headings: 'ELEGANT', corners: 'SQUARE' },
  { id: 'FOOD', title: 'Food', about: 'Warm paper and round pictures.', color: '#b5401c', font: 'ROUND', headings: 'WARM', corners: 'ROUND' },
  { id: 'TECH', title: 'Electronics', about: 'Dark top, much on one screen.', color: '#0a63e0', font: 'MODERN', headings: 'SHARP', corners: 'SOFT' },
  { id: 'HOME', title: 'Home and living', about: 'Quiet colours, wide pictures.', color: '#4d6147', font: 'MODERN', headings: 'WARM', corners: 'SQUARE' },
  { id: 'PLAY', title: 'Playful', about: 'Strong lines and colour, for toys and gifts.', color: '#7a35d6', font: 'ROUND', headings: 'ROUND', corners: 'ROUND' },
]

/** The smaller choices. Null leaves a thing to the design. */
export interface Looks {
  headings: string | null; width: string | null; top: string | null; menu: string | null; cards: string | null; pictures: string | null; row: string | null; space: string | null
  buttons: string | null; paper: string | null; foot: string | null; size: string | null; still: boolean; loose: boolean; news: string | null; newsTo: string | null
}
export interface Look { design: string; color: string; font: string; corners: string; look: string; logo: string | null; looks: Looks }

export const letters: Record<string, string> = { MODERN: 'Modern', SHARP: 'Sharp', ROUND: 'Round', WARM: 'Warm, with small feet', ELEGANT: 'Elegant, high contrast', CLASSIC: 'Classic, like a book', FRIENDLY: 'Friendly' }

type Choice = Exclude<keyof Looks, 'still' | 'loose' | 'news' | 'newsTo'>
export const choices: { name: Choice; label: string; options: Record<string, string> }[] = [
  { name: 'headings', label: 'Letters of headings', options: letters },
  { name: 'size', label: 'Size of text', options: { SMALL: 'Small', LARGE: 'Large' } },
  { name: 'paper', label: 'Background', options: { WHITE: 'White', WARM: 'Warm', COOL: 'Cool', TINT: 'A little of your colour' } },
  { name: 'width', label: 'Width', options: { WIDE: 'Wide', FULL: 'From edge to edge' } },
  { name: 'space', label: 'Space between parts', options: { TIGHT: 'Little', AIRY: 'Much' } },
  { name: 'top', label: 'Bar at the top', options: { LIGHT: 'Light', DARK: 'Dark', BRAND: 'In your colour' } },
  { name: 'menu', label: 'Menu', options: { LEFT: 'Left', CENTER: 'In the middle' } },
  { name: 'buttons', label: 'Buttons', options: { PLAIN: 'Filled', OUTLINE: 'Only a line', PILL: 'Round ends', RAISED: 'With a shadow' } },
  { name: 'cards', label: 'Products', options: { PLAIN: 'Without a frame', LINE: 'With a line around', SHADOW: 'With a shadow' } },
  { name: 'pictures', label: 'Pictures of products', options: { SQUARE: 'Square', TALL: 'Tall', WIDE: 'Wide' } },
  { name: 'row', label: 'Products in a row, on a computer', options: { TWO: '2', THREE: '3', FOUR: '4', FIVE: '5' } },
  { name: 'foot', label: 'Bottom of the page', options: { LIGHT: 'Light', DARK: 'Dark', BRAND: 'In your colour' } },
]

/** What a design brings with it. A line of news stays, as it is about the shop and not the look. */
export function dressed(look: Look, d: Design): Partial<Look> {
  const none = Object.fromEntries(choices.map((c) => [c.name, null])) as Record<Choice, null>
  return { design: d.id, color: d.color, font: d.font, corners: d.corners, looks: { ...look.looks, ...none, headings: d.headings } }
}
/** How many smaller choices were made. */
export const chosen = (look: Look) => choices.filter((c) => look.looks[c.name]).length
