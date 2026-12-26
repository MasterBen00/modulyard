import { useQueryClient } from '@tanstack/vue-query'

/** After a change here: the record, its lists and every CRM panel show it. */
export function useRefresh() {
  const client = useQueryClient()
  return () => Promise.all(['record', 'list', 'side', 'crm', 'my-tasks'].map((key) => client.invalidateQueries({ queryKey: [key] })))
}
