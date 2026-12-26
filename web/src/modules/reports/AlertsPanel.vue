<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref } from 'vue'
import { get, post, remove } from '../../core/api'
import { useForm } from '../../core/ui/form'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { attempt } from '../../core/ui/toast'
import { type Figure, PRESETS, presetTitle, showFigure } from './reports'

interface Alert { id: string; figure: string; title: string; kind: Figure['kind']; way: 'ABOVE' | 'BELOW' | 'UNUSUAL'; amount: string | null; preset: string; crossed: boolean; lastValue: string | null; checkedOn: string | null; problem: string | null }

const props = defineProps<{ figures: Figure[] }>()
const client = useQueryClient()
const { data } = useQuery({ queryKey: ['figure-alerts'], queryFn: () => get<Alert[]>('/api/figure-alerts') })
const open = ref(false)
const form = reactive({ figure: '', way: 'ABOVE', amount: '', preset: 'THIS_MONTH' })
const chosen = computed(() => props.figures.find((f) => f.key === form.figure))
const { busy, problem, fields, submit } = useForm()
const again = () => client.invalidateQueries({ queryKey: ['figure-alerts'] })
const start = () => { Object.assign(form, { figure: '', way: 'ABOVE', amount: '', preset: 'THIS_MONTH' }); open.value = true }
async function save() {
  const body = { figure: form.figure || null, way: form.way, amount: form.way === 'UNUSUAL' ? null : String(form.amount).replaceAll(',', '').trim() || null, preset: form.preset }
  if (await submit(() => post('/api/figure-alerts', body))) { open.value = false; await again() }
}
const stop = (a: Alert) => attempt(async () => { await remove(`/api/figure-alerts/${a.id}`); await again() }, 'Alert removed')
const onDay = (a: Alert) => props.figures.find((f) => f.key === a.figure)?.onDay
const rule = (a: Alert) => a.way === 'UNUSUAL' ? 'When the last 7 days are far from usual' : `When ${a.way === 'ABOVE' ? 'above' : 'below'} ${showFigure(a, a.amount)}${onDay(a) ? '' : `, ${presetTitle(a.preset).toLowerCase()}`}`
</script>

<template>
  <section class="mb-8 max-w-4xl" aria-label="Your alerts">
    <div class="mb-3 flex flex-wrap items-center justify-between gap-2">
      <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-bell-ring" class="size-4 text-quiet" />Your alerts</h2>
      <UButton color="neutral" variant="outline" icon="i-lucide-plus" @click="start">Add an alert</UButton>
    </div>
    <p v-if="data && !data.length" class="text-sm text-quiet">Get a message when a figure crosses a limit, or is far from usual. It is checked every morning, and you hear about it once.</p>
    <ul v-else-if="data" class="panel divide-y divide-line text-sm">
      <li v-for="a in data" :key="a.id" class="flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3">
        <div class="min-w-0 flex-1 basis-64">
          <p class="font-medium">{{ a.title }} <UBadge v-if="a.crossed" color="warning" variant="outline" class="ml-1 rounded-full bg-panel">Now</UBadge></p>
          <p class="text-quiet">{{ rule(a) }}.{{ a.lastValue === null ? '' : ` This morning: ${showFigure(a, a.lastValue)}.` }}</p>
          <p v-if="a.problem" class="mt-1 text-bad">{{ a.problem }}</p>
        </div>
        <UButton color="neutral" variant="ghost" :aria-label="`Remove the alert for ${a.title}`" @click="stop(a)">Remove</UButton>
      </li>
    </ul>
    <ModalDialog v-if="open" title="Add an alert" @close="open = false">
      <form class="space-y-4" novalidate @submit.prevent="save">
        <FormField v-slot="f" label="Figure" required :error="fields.figure"><select :id="f.id" v-model="form.figure" class="input" :aria-invalid="f.invalid" :aria-describedby="f.describedby"><option value="" disabled>Choose…</option><option v-for="x in figures" :key="x.key" :value="x.key">{{ x.title }}</option></select></FormField>
        <p v-if="chosen" class="text-sm text-quiet">{{ chosen.about }}</p>
        <FormField v-slot="f" label="Tell me when it is" :error="fields.way"><select :id="f.id" v-model="form.way" class="input"><option value="ABOVE">Above a limit</option><option value="BELOW">Below a limit</option><option value="UNUSUAL">Far from usual, compared with 8 weeks before</option></select></FormField>
        <div v-if="form.way !== 'UNUSUAL'" class="grid grid-cols-2 gap-4">
          <FormField v-slot="f" label="Limit" required :error="fields.amount"><input :id="f.id" v-model="form.amount" class="input" inputmode="decimal" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /></FormField>
          <FormField v-if="!chosen?.onDay" v-slot="f" label="Counted over"><select :id="f.id" v-model="form.preset" class="input"><option v-for="[key, title] in PRESETS" :key="key" :value="key">{{ title }}</option></select></FormField>
        </div>
        <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
        <UButton type="submit" :loading="busy">Add alert</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
