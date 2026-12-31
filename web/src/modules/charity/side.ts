import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { attempt } from '../../core/ui/toast'

/** What a panel shows, and how it is loaded again after a change. */
export function useSide<T>(type: string, id: string, path: string, enabled = true) {
  const client = useQueryClient()
  const { data } = useQuery({ queryKey: ['side', type, id], queryFn: () => get<T>(path), enabled })
  const refresh = () => Promise.all(['record', 'list', 'side', 'charity'].map((k) => client.invalidateQueries({ queryKey: [k] })))
  return { data, refresh }
}
export const copy = (address: string) => attempt(() => navigator.clipboard.writeText(address), 'Copied')
