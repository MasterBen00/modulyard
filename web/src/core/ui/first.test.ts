import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import { defineComponent, nextTick, ref } from 'vue'
import { useFirst } from './first'

describe('the first part of a long list', () => {
  it('shows more when asked, starts again for another choice, and is whole on paper', async () => {
    const list = ref(Array.from({ length: 1000 }, (_, i) => i)), choice = ref('')
    let part!: ReturnType<typeof useFirst<number>>
    const page = mount(defineComponent({ setup() { part = useFirst(list, 100, choice); return () => null } }))
    expect([part.shown.value.length, part.left.value]).toEqual([100, 900])
    part.more()
    expect([part.shown.value.length, part.left.value]).toEqual([600, 400])
    choice.value = 'Sales'
    await nextTick()
    expect(part.shown.value.length).toBe(100)
    window.dispatchEvent(new Event('beforeprint'))
    expect(part.left.value).toBe(0)
    page.unmount()
  })
  it('leaves a short list alone', () => {
    let part!: ReturnType<typeof useFirst<number>>
    mount(defineComponent({ setup() { part = useFirst(() => [1, 2]); return () => null } }))
    expect([part.shown.value, part.left.value]).toEqual([[1, 2], 0])
  })
})
