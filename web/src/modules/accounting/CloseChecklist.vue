<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoment, today } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { attempt } from '../../core/ui/toast'

/** The steps of one month. With `only`, just that one. */
const props = defineProps<{ month: string; title: string; only?: string }>()
interface Step { id: string; name: string; about: string | null; assignee: string; dueOn: string; needed: boolean; doneBy: string | null; doneAt: string | null; note: string | null; mayTick: boolean }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['list', 'close-steps', props.month], queryFn: () => get<Step[]>(`/api/accounting/months/${props.month}/steps`), select: (all) => all.filter((s) => !props.only || s.id === props.only) })
const doing = ref<Step | null>(null)
const note = ref('')
const late = (s: Step) => !s.doneBy && s.dueOn < today()
async function tick(step: Step, done: boolean) {
  if (await attempt(() => post(`/api/accounting/months/${props.month}/steps/${step.id}`, { done, note: note.value || null }), done ? 'Done' : 'Opened again')) await client.invalidateQueries({ queryKey: ['list', 'close-steps'] })
  doing.value = null
  note.value = ''
}
</script>

<template>
  <section class="panel p-5 text-sm" :aria-label="`Steps of ${title}`">
    <div class="flex items-baseline justify-between gap-3"><h2 class="font-semibold">{{ title }}</h2><span v-if="data?.length" class="text-quiet">{{ data.filter((s) => s.doneBy).length }} of {{ data.length }} done</span></div>
    <p v-if="error" role="alert" class="mt-2 text-bad">{{ error.message }}</p>
    <p v-else-if="data && !data.length" class="mt-2 text-quiet">No steps. Under Month-end steps you say what has to be done each month, and by whom.</p>
    <ul v-else class="mt-2 divide-y divide-line">
      <li v-for="s in data" :key="s.id" class="flex items-start gap-3 py-3">
        <UIcon :name="s.doneBy ? 'i-lucide-circle-check' : 'i-lucide-circle'" class="mt-0.5 size-5 shrink-0" :class="s.doneBy ? 'text-success' : 'text-quiet'" />
        <span class="min-w-0 flex-1"><span class="font-medium">{{ s.name }}</span> <UBadge v-if="!s.needed" color="neutral" variant="subtle">Not needed to close</UBadge>
          <span class="block" :class="late(s) ? 'text-bad' : 'text-quiet'">{{ s.doneBy ? `Done by ${s.doneBy}, ${formatMoment(s.doneAt)}` : `${s.assignee}, ${late(s) ? 'was due' : 'by'} ${formatDate(s.dueOn)}` }}</span>
          <span v-if="s.note" class="block">{{ s.note }}</span><span v-else-if="s.about && !s.doneBy" class="block whitespace-pre-line text-quiet">{{ s.about }}</span></span>
        <UButton v-if="s.mayTick && !s.doneBy" size="sm" color="neutral" variant="outline" :aria-label="`Done: ${s.name}`" @click="doing = s">Done</UButton>
        <UButton v-else-if="s.mayTick" size="sm" color="neutral" variant="ghost" :aria-label="`Not done after all: ${s.name}`" @click="tick(s, false)">Undo</UButton>
      </li>
    </ul>
    <ModalDialog v-if="doing" :title="doing.name" @close="doing = null">
      <form class="space-y-4" novalidate @submit.prevent="tick(doing, true)"><TextField v-model="note" label="Note" help="For example what you found, or where the proof is." /><UButton type="submit">It is done for {{ title }}</UButton></form>
    </ModalDialog>
  </section>
</template>
