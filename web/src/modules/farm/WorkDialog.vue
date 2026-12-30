<script setup lang="ts">
import { ref } from 'vue'
import { get, post } from '../../core/api'
import { fromWallClock, toWallClock } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { KINDS, numberOf, type Task } from './kit'

/** Work that was done: a planned task, or something nobody planned. The goods leave the stock when it is saved. */
const props = defineProps<{ task?: Task | null; planting?: string | null; field?: string | null; herd?: string | null; place?: string; kind?: string; name?: string; goods?: { item: string; name: string; quantity: string; unit: string }[] }>()
const emit = defineEmits<{ close: []; done: [] }>()
interface Row { key: number; item: string | null; name: string; quantity: string; unit: string; lot: string; hint: string | null }
const form = useForm()
const t = props.task
const planting = t ? t.planting : props.planting ?? null
let keys = 0
const line = (g?: { item: string; name: string; quantity: string; unit: string }): Row => ({ key: keys++, item: g?.item ?? null, name: g?.name ?? '', quantity: g ? String(Number(g.quantity)) : '', unit: g?.unit ?? '', lot: '', hint: null })
const rows = ref<Row[]>((t?.goods ?? props.goods ?? []).map(line))
const v = ref({ title: t?.title ?? props.name ?? '', kind: t?.kind ?? props.kind ?? 'OTHER', at: toWallClock(new Date().toISOString()), hours: t?.hours ?? '', otherCost: '', weather: '', result: '' })
async function hint(r: Row) {
  r.hint = null
  if (!r.item) return
  try {
    const h = await get<{ text: string | null; unit: string }>(`/api/farm/hints/${r.item}${planting ? `?planting=${planting}` : ''}`)
    r.hint = h.text
    r.unit = h.unit
  } catch { /* The server says so when saving. */ }
}
rows.value.forEach((r) => void hint(r))
const more = ref(false)
async function save() {
  const x = v.value
  const done = { at: fromWallClock(x.at), hours: numberOf(x.hours), otherCost: numberOf(x.otherCost), weather: x.weather.trim() || null, result: x.result.trim() || null, lines: rows.value.map((r) => ({ item: r.item, quantity: numberOf(r.quantity), lot: r.lot.trim() || null })) }
  if (!(await form.submit(() => (t ? post(`/api/farm/work/${t.id}/done`, done) : post('/api/farm/work', { title: x.title.trim() || KINDS[x.kind], kind: x.kind, planting: props.planting ?? null, field: props.field ?? null, herd: props.herd ?? null, done }))))) return
  toast('Written into the diary')
  emit('done')
}
</script>

<template>
  <ModalDialog :title="t ? t.title : 'Write down work'" @close="emit('close')">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <p v-if="t?.place || place" class="text-quiet">{{ t?.place ?? place }}</p>
      <template v-if="!t"><FormField v-slot="x" label="Kind" :error="form.fields.value.kind"><select :id="x.id" v-model="v.kind" class="input"><option v-for="(name, key) in KINDS" :key="key" :value="key">{{ name }}</option></select></FormField><TextField v-model="v.title" label="What was done" help="Left empty, the kind of work." maxlength="200" :error="form.fields.value.title" /></template>
      <div class="grid grid-cols-2 gap-3"><TextField v-model="v.at" type="datetime-local" label="When" :error="form.fields.value.at" /><TextField v-model="v.hours" label="Hours of work" inputmode="decimal" :error="form.fields.value.hours" /></div>
      <section aria-label="Goods" class="space-y-3"><h3 class="font-medium">Goods that were used</h3>
        <div v-for="(r, i) in rows" :key="r.key" role="group" :aria-label="`Goods ${i + 1}`" class="space-y-3 rounded-md border border-line p-3"><FormField v-slot="x" label="What" :error="form.fields.value[`lines.${i}.item`]"><LinkInput v-bind="x" v-model="r.item" link-to="catalogue.item" :label="r.name" @update:model-value="hint(r)" /></FormField><div class="grid grid-cols-2 gap-3"><TextField v-model="r.quantity" :label="r.unit ? `How much, ${r.unit}` : 'How much'" inputmode="decimal" :error="form.fields.value[`lines.${i}.quantity`]" /><TextField v-model="r.lot" label="Batch" help="Empty: the oldest." maxlength="100" /></div><p v-if="r.hint" class="rounded bg-warning/15 px-2 py-1.5">{{ r.hint }}</p><button type="button" class="link" @click="rows.splice(i, 1)">Take it out</button></div>
        <UButton type="button" color="neutral" variant="outline" icon="i-lucide-plus" @click="rows.push(line())">Add goods</UButton></section>
      <button v-if="!more && v.kind !== 'SPRAY'" type="button" class="link" @click="more = true">Weather, result and other costs</button>
      <template v-else><TextField v-model="v.weather" label="Weather" placeholder="14 °C, wind 6 km/h" maxlength="200" /><TextField v-model="v.result" label="What you saw" maxlength="500" /><TextField v-model="v.otherCost" label="Other cost" inputmode="decimal" help="Such as a hired machine. It is only for your own count, not a payment." :error="form.fields.value.otherCost" /></template>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">It is done</UButton></div>
    </form>
  </ModalDialog>
</template>
