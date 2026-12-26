<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, put } from '../../core/api'
import { formatMoment } from '../../core/format'
import FilterDialog from '../../core/records/FilterDialog.vue'
import { operators, show, typesQuery, type Filter, type Rec, type RecordType } from '../../core/records/types'
import { attempt } from '../../core/ui/toast'
import PeopleCounts from './PeopleCounts.vue'

type Named = Filter & { label?: string | null }
interface View { kind: string; filters: Named[]; words: string; workedOutAt: string | null; counts: Record<string, number> | null; people: { contact: string; name: string; email: string | null; included: boolean; detail: string }[] | null }
const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const key = ['marketing-audience', props.record.id]
const { data, error } = useQuery({ queryKey: [...key, props.record.values.kind], queryFn: () => get<View>(`/api/m/marketing/audiences/${props.record.id}`) })
const { data: types } = useQuery(typesQuery)
const contacts = computed(() => types.value?.find((t) => t.key === 'contacts.contact'))
const changeable = computed(() => props.type.canEdit && !props.record.archived && !!data.value?.counts)
const adding = ref(false)
const busy = ref(false)
async function act(work: () => Promise<unknown>, done: string) {
  busy.value = true
  if (await attempt(work, done)) await Promise.all([client.invalidateQueries({ queryKey: key }), client.invalidateQueries({ queryKey: ['record', props.type.key, props.record.id] })])
  busy.value = false
}
const save = (filters: Named[]) => act(() => put(`/api/m/marketing/audiences/${props.record.id}/filters`, { filters }), 'Saved')
const fix = () => act(() => post(`/api/m/marketing/audiences/${props.record.id}/fix`), 'These are the people now')
function words(f: Named) {
  const field = contacts.value?.fields.find((x) => x.name === f.field)
  if (!field) return f.field
  return `${field.title} ${operators(field).find((o) => o.value === f.operator)?.title ?? f.operator}${f.value === null ? '' : ` ${show(field, f.value, f.label ?? undefined)}`}`
}
</script>

<template>
  <section class="panel space-y-4 p-4 text-sm" aria-label="Who is in it">
    <h2 class="font-semibold">Who is in it</h2>
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="h-28 w-full" aria-label="Loading" />
    <template v-else>
      <div>
        <p class="mb-2 text-quiet">{{ data.filters.length ? 'Contacts for whom all of this is true:' : 'All contacts. Add a filter to choose some of them.' }}</p>
        <ul v-if="data.filters.length" class="mb-3 flex flex-wrap gap-2"><li v-for="(f, i) in data.filters" :key="i" class="flex max-w-full items-center gap-1 rounded-full border border-line py-0.5 pl-3" :class="changeable ? 'pr-1' : 'pr-3'"><span class="min-w-0 break-words">{{ words(f) }}</span><UButton v-if="changeable" size="xs" color="neutral" variant="ghost" icon="i-lucide-x" class="rounded-full" :aria-label="`Remove filter: ${words(f)}`" @click="save(data.filters.filter((_, k) => k !== i))" /></li></ul>
        <UButton v-if="changeable && contacts" color="neutral" variant="outline" icon="i-lucide-list-filter" :disabled="busy" @click="adding = true">Add filter</UButton>
      </div>
      <div v-if="data.kind === 'FIXED'" class="space-y-2 rounded-lg border border-line p-3">
        <p>{{ data.workedOutAt ? `Fixed on ${formatMoment(data.workedOutAt)}. New contacts do not come in by themselves.` : 'Nobody is in it yet.' }}</p>
        <UButton v-if="changeable" color="neutral" variant="outline" icon="i-lucide-pin" :loading="busy" @click="fix">{{ data.workedOutAt ? 'Work it out again' : 'Fix who matches now' }}</UButton>
      </div>
      <template v-if="data.counts">
        <PeopleCounts :counts="data.counts" />
        <details v-if="data.people?.length"><summary class="font-medium">Look at the first {{ data.people.length }}</summary>
          <ul class="mt-2 max-h-96 divide-y divide-line overflow-y-auto"><li v-for="p in data.people" :key="p.contact" class="py-2"><RouterLink :to="`/r/contacts.contact/${p.contact}`" class="link">{{ p.name }}</RouterLink><p class="break-words text-quiet">{{ p.detail }}</p></li></ul>
        </details>
      </template>
      <p v-else class="text-quiet">You need access to every contact to see or change who is in it.</p>
    </template>
  </section>
  <FilterDialog v-if="adding && contacts && data" :type="contacts" @close="adding = false" @add="save([...data.filters, $event]); adding = false" />
</template>
