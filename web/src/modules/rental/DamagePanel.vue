<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import ComparePhotos from './ComparePhotos.vue'
import { can } from '../../core/session'
import type { View } from './kit'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import { shrink } from '../../core/ui/pictures'
import { attempt } from '../../core/ui/toast'
import type { Picture } from './kit'

/** The proof for a damage case. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const path = `/api/rental/damages/${props.record.id}/pictures`
const contract = computed(() => props.record.values.contractId as string | null)
const { data: view } = useQuery({ queryKey: computed(() => ['rental', 'view', contract.value]), queryFn: () => get<View>(`/api/rental/contracts/${contract.value}`), enabled: computed(() => !!contract.value && can('rental.contract.view')), retry: false })
const before = computed(() => view.value?.handovers.some((h) => h.kind === 'OUT' && h.pictures.some((p) => p.kind === 'PHOTO')))
const { data } = useQuery({ queryKey: ['rental', 'pictures', props.record.id], queryFn: () => get<Picture[]>(path) })
const busy = ref(false)
async function add(files: File[]) {
  busy.value = true
  await attempt(async () => { for (const f of files) await post(path, { content: await shrink(f, 1600) }) }, files.length > 1 ? 'Photos added' : 'Photo added')
  await client.invalidateQueries({ queryKey: ['rental', 'pictures', props.record.id] })
  busy.value = false
}
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Photos">
    <h2 class="font-semibold">Photos</h2>
    <p v-if="data && !data.length" class="mt-1 text-quiet">A charge needs a photo or another proof.</p>
    <div v-if="data?.length" class="mt-3 flex flex-wrap gap-2"><a v-for="(p, i) in data" :key="p.id" :href="`/api/rental/pictures/${p.id}`" target="_blank" rel="noopener"><img :src="`/api/rental/pictures/${p.id}`" :alt="`Photo ${i + 1} of the damage`" loading="lazy" class="size-24 rounded-lg border border-edge object-cover" /></a></div>
    <details v-if="data?.length && before" class="mt-3"><summary class="link cursor-pointer">Compare with the handover</summary><ComparePhotos class="mt-3" :handovers="view!.handovers" :about="data[0]!.about" :after="data" /></details>
    <PhotoButton v-if="type.canEdit && !record.archived" :label="busy ? 'Adding' : 'Add photos'" class="mt-3" @photos="add" />
  </section>
</template>
