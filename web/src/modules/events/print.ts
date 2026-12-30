import { nextTick, ref } from 'vue'

/** Puts something for the printer on the page, prints it, and takes it away again. */
export function usePrint<T>() {
  const printing = ref<T | null>(null)
  async function print(what: T) {
    printing.value = what
    await nextTick()
    window.print()
    printing.value = null
  }
  return { printing, print }
}
