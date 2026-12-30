<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, put } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { attempt, toast } from '../../core/ui/toast'
import { useForm } from '../../core/ui/form'
import DesignPick from './DesignPick.vue'
import type { Look } from './designs'
import PicturePick from './PicturePick.vue'
import { pictureUrl } from './pictures'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { url: string | null; logo: string | null; canEdit: boolean; look: Look }
const { data, refetch } = useQuery({ queryKey: computed(() => ['website', 'other', props.record.id, props.record.version]), queryFn: () => get<View>(`/api/website/others/${props.record.id}`) })
const logo = computed({
  get: () => data.value?.logo ?? null,
  set: async (picture) => { await attempt(() => put(`/api/website/others/${props.record.id}/logo`, { logo: picture }), 'Saved'); await refetch() },
})
const form = useForm()
const look = ref<Look>()
const open = ref(false)
watch(data, (d) => { if (d) look.value = JSON.parse(JSON.stringify(d.look)) as Look }, { immediate: true })
const client = useQueryClient()
async function save() {
  if (!(await form.submit(() => put(`/api/website/others/${props.record.id}/look`, look.value)))) return
  toast('Saved')
  await Promise.all([refetch(), client.invalidateQueries({ queryKey: ['record', props.type.key, props.record.id] })])
}
</script>

<template>
  <section v-if="data" class="panel space-y-3 p-4 text-sm" aria-label="Website">
    <a v-if="data.url" :href="data.url" target="_blank" rel="noopener" class="font-medium text-brand break-words hover:underline">Open the website <UIcon name="i-lucide-external-link" class="inline-block align-[-0.125em]" /></a>
    <p v-else>Nobody can open this website yet. Make its first pages, publish them, and then set it to Online.</p>
    <PicturePick v-if="data.canEdit" v-model="logo" label="Choose a logo" />
    <img v-else-if="data.logo" :src="pictureUrl(data.logo)" alt="Logo" class="h-16 max-w-32 object-contain" />
    <template v-if="data.canEdit && look">
      <UButton color="neutral" variant="outline" icon="i-lucide-palette" :aria-expanded="open" @click="open = !open">Change the look</UButton>
      <form v-if="open" class="space-y-5 border-t border-line pt-4" novalidate @submit.prevent="save">
        <DesignPick v-model="look" :fields="form.fields.value" :preview="`/api/website/others/${record.id}/look/preview`" />
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Save the look</UButton>
      </form>
    </template>
    <p class="text-quiet">Payment, delivery, returns and customers are the same as on the main website. A page or a moved address belongs to the website chosen in it. Its products are all those of the store, or only one brand or category.</p>
  </section>
</template>
