import { onUnmounted, watchEffect } from 'vue'
import { company } from '../session'

let shownBy: symbol | null = null

/** What the browser tab says. Each page names itself, so tabs, history and screen readers can tell them apart. */
export function usePageTitle(title: () => string) {
  const me = Symbol()
  watchEffect(() => {
    shownBy = me
    document.title = [title(), company.value?.name].filter(Boolean).join(', ')
  })
  // The next page may have taken over already.
  onUnmounted(() => { if (shownBy === me) document.title = company.value?.name ?? 'Modulyard' })
}
