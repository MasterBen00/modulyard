<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; record: Rec }>()
const allowed = can('hr.applicant.view')
const { data } = useQuery({ queryKey: computed(() => ['hr', 'opening', props.record.id, props.record.version]), queryFn: () => get<{ page: string | null; steps: { state: string; people: number }[] }>(`/api/hr/openings/${props.record.id}`), enabled: allowed })
const steps = [['NEW', 'New'], ['TALKS', 'In talks'], ['OFFER', 'Has an offer'], ['HIRED', 'Hired'], ['REFUSED', 'Not chosen']] as const
const people = (state: string) => data.value?.steps.find((s) => s.state === state)?.people ?? 0
const address = computed(() => location.origin + data.value?.page)
const copy = () => attempt(() => navigator.clipboard.writeText(address.value), 'Copied')
</script>

<template>
  <section v-if="allowed && data" class="panel p-5 text-sm" aria-label="Applicants">
    <h2 class="font-semibold">Applicants</h2>
    <dl class="mt-3 space-y-1.5"><div v-for="[key, title] in steps" :key="key" class="flex justify-between gap-4"><dt class="text-quiet">{{ title }}</dt><dd class="font-medium tabular-nums">{{ people(key) }}</dd></div></dl>
    <div v-if="data.page" class="mt-4 border-t border-line pt-4">
      <p class="text-quiet">People can apply here:</p>
      <a :href="data.page" target="_blank" class="link break-all">{{ address }}</a>
      <UButton class="mt-2" size="sm" color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy the address</UButton>
    </div>
    <p v-else class="mt-4 text-quiet">It is not on the jobs page now.</p>
  </section>
</template>
