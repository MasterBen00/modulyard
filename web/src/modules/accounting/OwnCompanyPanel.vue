<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, put } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { can, me } from '../../core/session'
import { attempt } from '../../core/ui/toast'

/** Says that a contact is another company of the same owner. Only for people who are in more than one company. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const others = computed(() => (can('accounting.settings.manage') ? (me.value?.companies.filter((c) => c.id !== me.value!.companyId) ?? []) : []))
const client = useQueryClient()
const key = computed(() => ['own-company', props.record.id])
const { data } = useQuery({ queryKey: key, queryFn: () => get<{ link: { companyId: string; name: string } | null }>(`/api/accounting/own-companies/${props.record.id}`), enabled: () => others.value.length > 0 })
const busy = ref(false)
async function choose(event: Event) {
  const companyId = (event.target as HTMLSelectElement).value || null
  busy.value = true
  await attempt(() => put(`/api/accounting/own-companies/${props.record.id}`, { companyId }), 'Saved')
  await client.invalidateQueries({ queryKey: key.value })
  busy.value = false
}
</script>

<template>
  <section v-if="others.length && data" class="panel p-4 text-sm" aria-label="Your own company">
    <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-building-2" class="size-4 text-quiet" />Your own company</h2>
    <p class="mt-1 text-quiet">Is this one of your companies? An invoice you post to it then becomes a draft bill there.</p>
    <select class="input mt-3" aria-label="Which company this is" :value="data.link?.companyId ?? ''" :disabled="busy" @change="choose">
      <option value="">No</option><option v-for="c in others" :key="c.id" :value="c.id">{{ c.name }}</option>
      <option v-if="data.link && !others.some((c) => c.id === data!.link!.companyId)" :value="data.link.companyId">{{ data.link.name }}</option>
    </select>
    <RouterLink v-if="data.link && can('accounting.reports.view')" to="/accounting/own-companies" class="link mt-3 inline-block">Compare both books</RouterLink>
  </section>
</template>
