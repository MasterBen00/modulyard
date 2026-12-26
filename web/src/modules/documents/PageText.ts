import { h, type FunctionalComponent, type VNodeChild } from 'vue'
import { marks } from '../../core/ui/marks'

/** A wiki page: headings with # and ##, and otherwise the same marks as in the chat. It makes elements and never HTML. */
const PageText: FunctionalComponent<{ text: string }> = ({ text }) => {
  const found: VNodeChild[] = []
  let part: string[] = [], code = false
  const flush = () => { if (part.join('').trim()) found.push(h('div', { class: 'space-y-3' }, marks(part.join('\n')))); part = [] }
  for (const line of text.split('\n')) {
    if (line.startsWith('```')) code = !code
    const [, marksBefore, title] = (!code && /^(#{1,3})\s+(\S.*)$/.exec(line)) || []
    if (!title) { part.push(line); continue }
    flush()
    const level = marksBefore!.length
    found.push(h(`h${level + 1}`, { class: ['mt-6 text-lg font-semibold', 'mt-5 text-base font-semibold', 'mt-4 text-sm font-semibold'][level - 1] }, title))
  }
  flush()
  return found
}
PageText.props = ['text']
export default PageText
