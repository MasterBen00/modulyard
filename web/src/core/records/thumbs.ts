import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, type Ref } from 'vue'
import { post } from '../api'

/** The newest picture of each record, as addresses. */
export function useThumbs(type: Ref<string>, ids: Ref<string[]>, enabled: Ref<boolean>) {
  const { data } = useQuery({
    queryKey: computed(() => ['side', type.value, 'pictures', ids.value]), placeholderData: keepPreviousData, staleTime: 60_000, retry: false,
    enabled: computed(() => enabled.value && ids.value.length > 0), queryFn: () => post<Record<string, string>>(`/api/files/pictures/${type.value}`, { ids: ids.value }),
  })
  return (id: string) => (data.value?.[id] ? `/api/files/${data.value[id]}?preview=true` : null)
}
