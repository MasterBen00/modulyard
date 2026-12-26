<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, put } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import FileButton from '../../core/ui/FileButton.vue'
import { attempt } from '../../core/ui/toast'
import { moved } from './blocks'
import { pictureUrl, upload } from './pictures'

/** The pictures customers see. The first one is also on the cards. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const { data, refetch } = useQuery({ queryKey: computed(() => ['website-product', props.record.id, props.record.version]), queryFn: () => get<{ pictures: string[]; url: string | null; canEdit: boolean }>(`/api/website/products/${props.record.id}`) })
const busy = ref(false)
async function save(pictures: string[]) {
  busy.value = true
  await attempt(() => put(`/api/website/products/${props.record.id}/pictures`, { pictures }))
  await refetch()
  busy.value = false
}
async function add(event: Event) {
  const input = event.target as HTMLInputElement
  const files = [...(input.files ?? [])]
  input.value = ''
  busy.value = true
  const made: string[] = []
  await attempt(async () => { for (const file of files) made.push(await upload(file)) })
  if (made.length) await save([...(data.value?.pictures ?? []), ...made])
  busy.value = false
}
</script>

<template>
  <section v-if="!record.archived" class="panel space-y-3 p-4 text-sm" aria-label="Pictures">
    <h2 class="font-semibold">Pictures</h2>
    <p v-if="data && !data.pictures.length" class="text-quiet">Products with good pictures sell much better.</p>
    <ul v-if="data?.pictures.length" class="grid grid-cols-3 gap-2">
      <li v-for="(id, i) in data.pictures" :key="id" class="min-w-0">
        <img :src="pictureUrl(id)" :alt="`Picture ${i + 1}`" class="aspect-square w-full rounded-md border border-line object-cover" />
        <div v-if="data.canEdit" class="flex justify-between">
          <UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-arrow-left" :disabled="busy || !i" :aria-label="`Show picture ${i + 1} earlier`" @click="save(moved(data.pictures, i, i - 1))" />
          <UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-trash-2" :disabled="busy" :aria-label="`Remove picture ${i + 1}`" @click="save(data.pictures.filter((p) => p !== id))" />
          <UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-arrow-right" :disabled="busy || i === data.pictures.length - 1" :aria-label="`Show picture ${i + 1} later`" @click="save(moved(data.pictures, i, i + 1))" />
        </div>
      </li>
    </ul>
    <div class="flex flex-wrap gap-2">
      <FileButton v-if="data?.canEdit && data.pictures.length < 12" label="Add pictures" icon="i-lucide-image-plus" accept="image/png,image/jpeg,image/gif,image/webp" multiple :busy @change="add" />
      <UButton v-if="data?.url" :to="data.url" target="_blank" color="neutral" variant="outline" icon="i-lucide-external-link">Open in the store</UButton>
    </div>
  </section>
</template>
