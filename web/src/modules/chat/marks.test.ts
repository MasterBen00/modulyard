import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import { h } from 'vue'
import { merge, type Message } from './chat'
import { marks } from '../../core/ui/marks'

const shown = (text: string, names?: string[]) => mount({ render: () => h('div', marks(text, names)) }).element as HTMLElement
const html = (text: string, names?: string[]) => shown(text, names).innerHTML.replace(/<!--.*?-->/g, '').replace(/ (class|target|rel)="[^"]*"/g, '')

describe('marks', () => {
  it('shows bold, italic, code and links', () => {
    expect(html('a *big* and _small_ `x*y*z`')).toBe('<p>a <strong>big</strong> and <em>small</em> <code>x*y*z</code></p>')
    expect(html('see https://example.test/a_b_c. ok')).toBe('<p>see <a href="https://example.test/a_b_c">https://example.test/a_b_c</a>. ok</p>')
    expect(html('```\n<b>*x*\n```')).toBe('<pre><code>&lt;b&gt;*x*</code></pre>')
  })
  it('leaves sums, names with lines and lone marks alone', () => {
    for (const text of ['2*3*4', 'snake_case_name', '* not a list', 'a * b * c', 'price: 5*', '```open']) expect(shown(text).textContent).toBe(text === '* not a list' ? 'not a list' : text)
    expect(html('2*3*4 snake_case_name')).toBe('<p>2*3*4 snake_case_name</p>')
  })
  it('makes lists', () => {
    expect(html('Bring:\n- *pens*\n- paper\nThanks')).toBe('<p>Bring:</p><ul><li><strong>pens</strong></li><li>paper</li></ul><p>Thanks</p>')
    expect(html('3. three\n4. four')).toBe('<ol start="3"><li>three</li><li>four</li></ol>')
  })
  it('never makes elements out of what people write', () => {
    expect(html('<img src=x onerror=alert(1)> <script>alert(1)</script>')).toBe('<p>&lt;img src=x onerror=alert(1)&gt; &lt;script&gt;alert(1)&lt;/script&gt;</p>')
    expect(html('javascript:alert(1) data:text/html,x')).not.toContain('<a')
    expect(html('https://x.test/"onmouseover="alert(1)')).toBe('<p><a href="https://x.test/">https://x.test/</a>"onmouseover="alert(1)</p>')
  })
  it('marks only people who are mentioned', () => {
    expect(html('@Ann Lee and @Bob, a@everyone.test', ['Ann Lee'])).toBe('<p><span>@Ann Lee</span> and @Bob, a@everyone.test</p>')
    expect(html('Hi @everyone!')).toBe('<p>Hi <span>@everyone</span>!</p>')
  })
})

describe('merge', () => {
  const m = (seq: number, text = '') => ({ id: `m${seq}`, seq, text }) as Message
  it('keeps the order and changes what is there', () => {
    expect(merge([m(1), m(3)], [m(4), m(2), m(3, 'new')]).map((x) => x.id + x.text)).toEqual(['m1', 'm2', 'm3new', 'm4'])
  })
  it('leaves out what is outside the shown part', () => {
    expect(merge([m(5)], [m(2)]).map((x) => x.seq)).toEqual([5])
    expect(merge([m(5)], [m(9)], { newer: true }).map((x) => x.seq)).toEqual([5])
  })
})
