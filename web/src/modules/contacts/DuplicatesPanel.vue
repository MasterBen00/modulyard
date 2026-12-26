<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get, post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { attempt } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Match { id: string; name: string; email: string | null; phone: string | null; why: string }
const client = useQueryClient()
const matches = useQuery({ queryKey: ['duplicates', props.record.id], queryFn: () => get<Match[]>(`/api/contacts/${props.record.id}/duplicates`), enabled: !props.record.archived })
const chosen = ref<Match | null>(null)
const busy = ref(false)
async function merge() {
  busy.value = true
  if (await attempt(() => post(`/api/contacts/${props.record.id}/merge`, { other: chosen.value!.id }), 'Merged')) {
    chosen.value = null
    await client.invalidateQueries()
  }
  busy.value = false
}
</script>

<template>
  <section v-if="matches.data.value?.length && !record.archived" class="panel p-4 text-sm" aria-label="Possible duplicates">
    <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-copy" class="size-4 text-warning" />Possible duplicates</h2>
    <ul class="mt-2 divide-y divide-line">
      <li v-for="m in matches.data.value" :key="m.id" class="flex items-center justify-between gap-3 py-2 last:pb-0">
        <span class="min-w-0"><RouterLink :to="`/r/contacts.contact/${m.id}`" class="link block truncate">{{ m.name }}</RouterLink><span class="block truncate text-quiet">{{ m.why }}</span></span>
        <UButton v-if="type.canEdit && type.canArchive" color="neutral" variant="outline" :aria-label="`Merge ${m.name}`" @click="chosen = m">Merge</UButton>
      </li>
    </ul>
    <ModalDialog v-if="chosen" :title="`Merge ${chosen.name}?`" @close="chosen = null">
      <p>{{ record.values.name }} is kept. Its empty fields are filled in from {{ chosen.name }}, and everything linked to {{ chosen.name }} moves here.</p>
      <p class="mt-2 text-quiet">{{ chosen.name }} stays in the archive with its history, comments and files.</p>
      <UButton class="mt-4" :loading="busy" @click="merge">Merge</UButton>
    </ModalDialog>
  </section>
</template>
