<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import { shrink } from '../../core/ui/pictures'
import { attempt } from '../../core/ui/toast'

/** Photos of a repair, a meter, a receipt, or a home at move-in and move-out. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const of = computed(() => props.type.key.split('.')[1]!)
const at = computed(() => `/api/property/${of.value}/${props.record.id}/pictures`)
const client = useQueryClient()
const key = computed(() => ['property', 'pictures', props.record.id])
const { data } = useQuery({ queryKey: key, queryFn: () => get<{ id: string }[]>(at.value) })
const busy = ref(false)
const closed = computed(() => (of.value === 'inspection' && props.record.values.state === 'DONE') || (of.value === 'cost' && props.record.values.state !== 'DRAFT'))
const mayAdd = computed(() => props.type.canEdit && !props.record.archived && !closed.value)
async function add(files: File[]) {
  busy.value = true
  await attempt(async () => { for (const f of files) await post(at.value, { content: await shrink(f, 1600) }) })
  await client.invalidateQueries({ queryKey: key.value })
  busy.value = false
}
</script>

<template>
  <section v-if="data && (data.length || mayAdd)" class="panel p-4 text-sm" aria-label="Photos">
    <h2 class="font-semibold">{{ of === 'cost' ? 'Receipt' : 'Photos' }}</h2>
    <div v-if="data.length" class="mt-2 flex flex-wrap gap-2"><a v-for="(p, i) in data" :key="p.id" :href="`/api/property/pictures/${p.id}`" target="_blank" rel="noopener"><img :src="`/api/property/pictures/${p.id}`" :alt="`Photo ${i + 1}`" loading="lazy" class="size-20 rounded-lg border border-edge bg-raised object-cover" /></a></div>
    <div v-if="mayAdd" class="mt-3 flex items-center gap-3"><PhotoButton :label="of === 'cost' ? 'Add the receipt' : 'Add a photo'" @photos="add" /><span v-if="busy" class="text-quiet" role="status">Saving…</span></div>
  </section>
</template>
