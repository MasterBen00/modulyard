import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { nextTick, ref } from 'vue'
import { get } from '../../core/api'
import { attempt } from '../../core/ui/toast'

export function useRefresh() {
  const client = useQueryClient()
  return () => Promise.all(['record', 'list', 'side', 'storerooms'].map((k) => client.invalidateQueries({ queryKey: [k] })))
}
/** What a panel shows, and how it is loaded again after a change. */
export function useSide<T>(type: string, id: string, path: string) {
  const { data, error } = useQuery({ queryKey: ['side', type, id], queryFn: () => get<T>(path) })
  return { data, error, refresh: useRefresh() }
}
export const copy = (address: string) => attempt(() => navigator.clipboard.writeText(address), 'Copied')
/** Puts a paper on the page, prints it, and takes it away again. */
export function usePrint() {
  const printing = ref(false)
  async function print() {
    printing.value = true
    await nextTick()
    window.print()
    printing.value = false
  }
  return { printing, print }
}
