<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get, put } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { attempt } from '../../core/ui/toast'
import PicturePick from './PicturePick.vue'
import { pictureUrl } from './pictures'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { url: string | null; logo: string | null; canEdit: boolean }
const { data, refetch } = useQuery({ queryKey: computed(() => ['website', 'other', props.record.id, props.record.version]), queryFn: () => get<View>(`/api/website/others/${props.record.id}`) })
const logo = computed({
  get: () => data.value?.logo ?? null,
  set: async (picture) => { await attempt(() => put(`/api/website/others/${props.record.id}/logo`, { logo: picture }), 'Saved'); await refetch() },
})
</script>

<template>
  <section v-if="data" class="panel space-y-3 p-4 text-sm" aria-label="Website">
    <a v-if="data.url" :href="data.url" target="_blank" rel="noopener" class="font-medium text-brand break-words hover:underline">Open the website <UIcon name="i-lucide-external-link" class="inline-block align-[-0.125em]" /></a>
    <p v-else>Nobody can open this website yet. Make its first pages, publish them, and then set it to Online.</p>
    <PicturePick v-if="data.canEdit" v-model="logo" label="Choose a logo" />
    <img v-else-if="data.logo" :src="pictureUrl(data.logo)" alt="Logo" class="h-16 max-w-32 object-contain" />
    <p class="text-quiet">Payment, delivery, returns and customers are the same as on the main website. A page or a moved address belongs to the website chosen in it. Its products are all those of the store, or only one brand or category.</p>
  </section>
</template>
