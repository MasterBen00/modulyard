<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get, post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { attempt } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Match { id: string; name: string; email: string | null; phone: string | null; why: string }
interface Side { name: string; version: number; childSites: number }
interface Review { keep: Side; other: Side; differentCreditTerms: boolean }
const client = useQueryClient()
const matches = useQuery({ queryKey: ['duplicates', props.record.id], queryFn: () => get<Match[]>(`/api/contacts/${props.record.id}/duplicates`), enabled: !props.record.archived })
const chosen = ref<Match | null>(null)
const review = ref<Review | null>(null)
const busy = ref(false)
async function open(match: Match) {
  chosen.value = match
  review.value = null
  busy.value = true
  await attempt(async () => {
    const result = await get<Review>(`/api/contacts/${props.record.id}/merge-review/${match.id}`)
    if (chosen.value?.id === match.id) review.value = result
  })
  busy.value = false
}
async function merge() {
  const match = chosen.value
  const current = review.value
  if (!match || !current || busy.value) return
  busy.value = true
  if (await attempt(() => post(`/api/contacts/${props.record.id}/merge`, { other: match.id, keepVersion: current.keep.version, otherVersion: current.other.version }), 'Merged')) {
    chosen.value = null
    await client.invalidateQueries()
  } else review.value = null
  busy.value = false
}
</script>

<template>
  <section v-if="matches.data.value?.length && !record.archived" class="panel p-4 text-sm" aria-label="Possible duplicates">
    <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-copy" class="size-4 text-warning" />Possible duplicates</h2>
    <ul class="mt-2 divide-y divide-line">
      <li v-for="m in matches.data.value" :key="m.id" class="flex items-center justify-between gap-3 py-2 last:pb-0">
        <span class="min-w-0"><RouterLink :to="`/r/contacts.contact/${m.id}`" class="link block truncate">{{ m.name }}</RouterLink><span class="block truncate text-quiet">{{ m.why }}</span></span>
        <UButton v-if="type.canEdit && type.canArchive" color="neutral" variant="outline" :aria-label="`Merge ${m.name}`" :disabled="busy" @click="open(m)">Merge</UButton>
      </li>
    </ul>
    <ModalDialog v-if="chosen" :title="`Merge ${chosen.name}?`" @close="chosen = null">
      <template v-if="review">
        <p>{{ review.keep.name }} is kept. Its empty fields are filled in from {{ review.other.name }}, and linked records move to the kept contact.</p>
        <p class="mt-2 text-quiet">{{ review.other.name }} stays in the archive with its history, comments and files.</p>
        <p v-if="review.keep.childSites || review.other.childSites" class="mt-2">Child sites · {{ review.keep.childSites }} on the kept contact and {{ review.other.childSites }} on the duplicate.</p>
        <p v-if="review.differentCreditTerms" class="mt-2 text-warning">Credit terms or shared-credit settings differ. Check the kept contact's settings before confirming.</p>
        <UButton class="mt-4" :loading="busy" @click="merge">Merge</UButton>
      </template>
      <p v-else-if="busy" role="status">Loading merge review…</p>
      <UButton v-else @click="open(chosen)">Review again</UButton>
    </ModalDialog>
  </section>
</template>
