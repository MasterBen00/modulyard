import { h, type VNodeChild } from 'vue'

/**
 * Turns the few marks people may use into elements: *bold*, _italic_, `code`, ``` blocks, lists and links. Everything else stays text.
 * It makes elements and never HTML, so nothing in a message can become part of the page.
 */
export function marks(text: string, names: string[] = []): VNodeChild[] {
  const found: VNodeChild[] = []
  text.split(/```(?:\n)?/).forEach((part, i, parts) => {
    // An opening mark without its end is just text.
    if (i % 2 && i < parts.length - 1) found.push(h('pre', { class: 'my-1 overflow-x-auto rounded-lg border border-line bg-raised/60 p-3 text-[13px]' }, h('code', part.replace(/\n$/, ''))))
    else blocks(i % 2 ? '```' + part : part, names, found)
  })
  return found
}

function blocks(text: string, names: string[], found: VNodeChild[]) {
  const lines = text.split('\n')
  for (let i = 0; i < lines.length;) {
    const mark = kindOf(lines[i]!)
    const from = i
    while (i < lines.length && kindOf(lines[i]!) === mark) i++
    const group = lines.slice(from, i)
    if (mark === 'text') {
      const body = group.join('\n').replace(/^\n+|\n+$/g, '')
      if (body) found.push(h('p', { class: 'whitespace-pre-wrap' }, inline(body, names)))
    } else found.push(h(mark, { class: `${mark === 'ul' ? 'list-disc' : 'list-decimal'} my-0.5 space-y-0.5 pl-6`, start: mark === 'ol' ? parseInt(group[0]!) : undefined }, group.map((l) => h('li', inline(l.replace(/^\s*(?:[-*•]|\d{1,3}[.)])\s+/, ''), names)))))
  }
}
const kindOf = (line: string) => (/^\s*[-*•]\s+\S/.test(line) ? 'ul' : /^\s*\d{1,3}[.)]\s+\S/.test(line) ? 'ol' : 'text')

const escape = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')

function inline(text: string, names: string[]): VNodeChild[] {
  const people = [...names, 'everyone'].sort((a, b) => b.length - a.length).map(escape).join('|')
  // Marks count only around whole words, so 2*3*4 and snake_case_names stay as they are.
  const pattern = new RegExp(`(?<code>\`[^\`\\n]+\`)|(?<link>https?://[^\\s<>"]+)|(?<![\\w@])(?<name>@(?:${people}))(?!\\w)|(?<![\\w*])(?<bold>\\*{1,2}(?=\\S)[^*\\n]*[^\\s*]\\*{1,2})(?![\\w*])|(?<![\\w_])(?<italic>_(?=\\S)[^_\\n]*[^\\s_]_)(?![\\w_])`, 'gu')
  const found: VNodeChild[] = []
  let done = 0
  for (const match of text.matchAll(pattern)) {
    const { code, name, bold, italic } = match.groups!
    let whole = match[0]
    let made: VNodeChild
    if (code) made = h('code', { class: 'rounded bg-raised px-1 py-0.5 text-[0.9em]' }, code.slice(1, -1))
    else if (name) made = h('span', { class: 'rounded bg-brand/10 px-0.5 font-medium text-brand' }, name)
    else if (bold) made = h('strong', { class: 'font-semibold' }, inline(bold.replace(/^\*+|\*+$/g, ''), names))
    else if (italic) made = h('em', inline(italic.slice(1, -1), names))
    else {
      // A full stop or a closing bracket after an address belongs to the sentence.
      whole = whole.replace(/[.,;:!?'*_]+$/, '')
      if (whole.endsWith(')') && !whole.includes('(')) whole = whole.slice(0, -1)
      made = h('a', { href: whole, target: '_blank', rel: 'noopener noreferrer nofollow', class: 'link break-all' }, whole)
    }
    if (match.index > done) found.push(text.slice(done, match.index))
    found.push(made)
    done = match.index + whole.length
  }
  if (done < text.length) found.push(text.slice(done))
  return found
}
