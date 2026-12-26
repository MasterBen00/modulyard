<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment } from '../../core/format'
import { iconOf } from '../../core/menu'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'

interface Change { type: string; typeTitle: string; id: string; name: string; did: string; at: string; who: string | null; action: string | null; text: string; also: string[] }
const client = useQueryClient()
const mine = ref(true)
const { data, error } = useQuery({ queryKey: ['list', 'undo', mine], queryFn: () => get<Change[]>(`/api/undo?mine=${mine.value}`) })
const chosen = ref<Change | null>(null)
const busy = ref(false)
async function undo() {
  busy.value = true
  if (await attempt(() => post(`/api/undo/${chosen.value!.type}/${chosen.value!.id}`), 'Done')) chosen.value = null
  busy.value = false
  await client.invalidateQueries({ queryKey: ['list'] })
}
</script>

<template>
  <PageHeader title="Undo" note="What was done in the last two weeks, and how to take it back. Nothing is erased: a correction is added.">
    <label class="flex items-center gap-2 text-sm"><input type="checkbox" :checked="!mine" @change="mine = !mine" />Also what others did</label>
  </PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 w-full max-w-4xl rounded-xl" />
  <UEmpty v-else-if="!data.length" icon="i-lucide-undo-2" title="Nothing to undo" description="Posted documents, orders and archived records appear here after you work with them." class="max-w-3xl" />
  <ul v-else class="panel max-w-4xl divide-y divide-line text-sm">
    <li v-for="c in data" :key="c.id" class="flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3">
      <span class="grid size-8 shrink-0 place-items-center rounded-lg bg-brand/10 text-brand"><UIcon :name="iconOf(c.type)" class="size-4" /></span>
      <div class="min-w-0 flex-1 basis-56"><RouterLink :to="`/r/${c.type}/${c.id}`" class="font-medium hover:text-brand hover:underline">{{ c.typeTitle }} {{ c.name }}</RouterLink><p class="text-quiet">{{ c.who ?? 'By itself' }}, {{ c.did }}, {{ formatMoment(c.at) }}</p><p v-if="!c.action" class="mt-0.5 text-quiet">{{ c.text }}</p></div>
      <UButton v-if="c.action" color="neutral" variant="outline" icon="i-lucide-undo-2" :aria-label="`Undo ${c.typeTitle} ${c.name}`" @click="chosen = c">Undo</UButton>
    </li>
  </ul>
  <ModalDialog v-if="chosen" :title="`Undo ${chosen.typeTitle.toLowerCase()} ${chosen.name}?`" @close="chosen = null">
    <p class="text-sm">{{ chosen.text }}</p>
    <template v-if="chosen.also.length"><p class="mt-4 text-sm font-medium">This also changes</p><ul class="mt-1 list-disc pl-5 text-sm"><li v-for="a in chosen.also" :key="a">{{ a }}</li></ul></template>
    <div class="mt-5 flex gap-2"><UButton :loading="busy" @click="undo">Undo it</UButton><UButton color="neutral" variant="ghost" @click="chosen = null">Leave it</UButton></div>
  </ModalDialog>
</template>
