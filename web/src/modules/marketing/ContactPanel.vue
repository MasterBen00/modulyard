<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatMoment } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'

interface View { email: string | null; consent: string | null; state: string | null; blocked: string | null; givenOn: string | null; campaigns: { campaign: string; name: string; included: boolean; detail: string; state: string | null; note: string | null; at: string; clicked: boolean }[] }
const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: computed(() => ['marketing-contact', props.record.id, props.record.version]), queryFn: () => get<View>(`/api/m/marketing/contacts/${props.record.id}`), enabled: can('marketing.consent.view'), retry: false })
const status = computed(() => {
  const d = data.value
  if (!d?.email) return ''
  return !d.consent ? 'No permission is recorded, so no campaign mail goes to this address.' : d.state === 'LEFT' ? 'Left. No campaign mail goes to this address.' : d.blocked === 'BOUNCE' ? 'Blocked, as mail came back.' : d.blocked ? 'Blocked, as they marked mail as spam.'
    : d.state === 'PENDING' ? 'Was asked to confirm by email, and has not done so yet.' : `Said yes on ${formatDate(d.givenOn)}.`
})
</script>

<template>
  <section v-if="data?.email" class="panel space-y-3 p-4 text-sm" aria-label="Marketing">
    <h2 class="font-semibold">Marketing mail</h2>
    <p>{{ status }}</p>
    <RouterLink v-if="data.consent" :to="`/r/marketing.consent/${data.consent}`" class="link block">See the permission</RouterLink>
    <UButton v-else-if="can('marketing.consent.create')" color="neutral" variant="outline" icon="i-lucide-shield-check" :to="newWith('marketing.consent', { email: data.email, contactId: record.id }, { contactId: String(record.values.name) })">Write down a permission</UButton>
    <details v-if="data.campaigns.length"><summary class="font-medium">Campaigns, and why</summary>
      <ul class="mt-2 divide-y divide-line"><li v-for="c in data.campaigns" :key="c.campaign" class="py-2"><RouterLink :to="`/marketing/results/${c.campaign}`" class="link">{{ c.name }}</RouterLink><p class="break-words text-quiet">{{ c.note ?? c.detail }}</p><p class="text-quiet">{{ formatMoment(c.at) }}{{ c.clicked ? ' · Clicked' : '' }}</p></li></ul>
    </details>
  </section>
</template>
