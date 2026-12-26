<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { formatDate } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { lotProblem, split, type Lot } from './lots'
import * as money from './money'
import { amount, ask, bill, change, decimals, itemOf, online, removeLine, saveBill, shift } from './till'
import type { Line } from './types'

/** @property ask why the dialog opened by itself */
const props = defineProps<{ line: Line; ask?: string }>()
const emit = defineEmits<{ close: [] }>()
const units = computed(() => itemOf(props.line.itemId)?.units ?? [])
const quantity = ref(money.short(props.line.quantity).replace('-', ''))
const unit = ref(props.line.unitId)
const price = ref(props.line.own || props.line.list === null ? (money.isZero(props.line.price) ? '' : props.line.price) : '')
const discount = ref(props.line.discount ?? '')
const note = ref(props.line.note ?? '')
const course = ref(props.line.course ? String(props.line.course) : '')
const guest = ref(props.line.guest ? String(props.line.guest) : '')
const problems = ref<Record<string, string>>(props.ask ? { lots: props.ask } : {})
const tracking = computed(() => itemOf(props.line.itemId)?.tracking)
const lots = ref((props.line.lots ?? []).join('\n'))
const { data: here } = useQuery({ queryKey: ['pos', 'lots', props.line.itemId], enabled: computed(() => !!tracking.value && !props.line.returnsLine && online.value), staleTime: 0, queryFn: () => ask<Lot[]>('GET', `/api/pos/lots?till=${shift.value!.tillId}&item=${props.line.itemId}`) })
const choices = computed(() => (props.line.returnsLine ? (props.line.soldLots ?? []).map((number) => ({ number, expiresOn: null, free: '' })) : (here.value ?? [])).slice(0, 30))
const has = (number: string) => split(lots.value).some((l) => l.toLowerCase() === number.toLowerCase())
function toggle(number: string) {
  const now = split(lots.value).filter((l) => l.toLowerCase() !== number.toLowerCase())
  lots.value = (has(number) ? now : tracking.value === 'BATCH' ? [number] : [...now, number]).join('\n')
}
const back = !!props.line.returnsLine
const card = !!props.line.card

async function save() {
  const l = props.line
  const q = money.typed(quantity.value)
  const p = price.value.trim() ? money.typed(price.value) : null
  const d = discount.value.trim() ? money.typed(discount.value) : null
  const places = units.value.find((u) => u.id === unit.value)?.decimals ?? l.decimals
  problems.value = {}
  if (q === null || money.compare(q, 0) <= 0) problems.value.quantity = 'Enter a quantity above zero.'
  else if ((money.short(q).split('.')[1] ?? '').length > places) problems.value.quantity = places ? `Use up to ${places} digits after the point.` : 'Use a whole number.'
  else if (back && money.compare(q, l.most!) > 0) problems.value.quantity = `Only ${money.short(l.most!)} can come back.`
  if (price.value.trim() && (p === null || money.compare(p, 0) < 0 || (money.short(p).split('.')[1] ?? '').length > Math.max(decimals.value, 4))) problems.value.price = 'Enter a price.'
  if (!back && l.list === null && p === null) problems.value.price = card ? 'Enter what the card is worth.' : 'This item has no price. Enter one.'
  if (discount.value.trim() && (d === null || money.compare(d, 0) < 0 || money.compare(d, 100) > 0)) problems.value.discount = 'Use between 0 and 100.'
  const g = guest.value.trim() ? Number(money.typed(guest.value) ?? NaN) : null
  if (g !== null && !(Number.isInteger(g) && g >= 1 && g <= 1000)) problems.value.guest = 'Enter the number of the guest.'
  const wrong = q && tracking.value ? lotProblem({ quantity: q, unitId: unit.value, returnsLine: l.returnsLine }, itemOf(l.itemId), split(lots.value)) : ''
  if (wrong) problems.value.lots = wrong
  if (Object.keys(problems.value).length) return
  if (tracking.value) l.lots = split(lots.value)
  l.course = Number(course.value) || null
  l.guest = g
  if (!back) {
    const u = units.value.find((x) => x.id === unit.value)
    if (u && u.id !== l.unitId) Object.assign(l, { unitId: u.id, symbol: u.symbol, decimals: u.decimals })
    l.own = p !== null
    if (p !== null) l.price = p
    else if (l.list !== null) l.price = l.list
    l.discount = d && !money.isZero(d) ? d : null
  }
  l.note = note.value.trim() || null
  await change(l, back ? money.negate(q!) : q!)
  await saveBill()
  emit('close')
}
async function drop() {
  await removeLine(props.line)
  emit('close')
}
const step = (by: number) => { const next = money.add(money.typed(quantity.value) ?? '0', by); if (money.compare(next, 0) > 0) quantity.value = money.short(next) }
</script>

<template>
  <ModalDialog :title="line.name" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <FormField v-if="!card" v-slot="f" :label="back ? 'How much comes back' : 'Quantity'" :error="problems.quantity">
        <div class="flex gap-2">
          <UButton color="neutral" variant="outline" size="xl" icon="i-lucide-minus" aria-label="One less" @click="step(-1)" />
          <input :id="f.id" v-model="quantity" inputmode="decimal" autocomplete="off" autofocus class="input min-h-12 flex-1 text-center text-xl tabular-nums" :aria-invalid="f.invalid" :aria-describedby="f.describedby" @focus="($event.target as HTMLInputElement).select()" />
          <UButton color="neutral" variant="outline" size="xl" icon="i-lucide-plus" aria-label="One more" @click="step(1)" />
        </div>
      </FormField>
      <template v-if="!back">
        <FormField v-if="units.length > 1 && !card" v-slot="f" label="Unit"><select :id="f.id" v-model="unit" class="input min-h-11"><option v-for="u in units" :key="u.id" :value="u.id">{{ u.symbol }}{{ money.compare(u.quantity, 1) ? ` (${money.short(u.quantity)} ${units[0]!.symbol})` : '' }}</option></select></FormField>
        <div class="grid grid-cols-2 gap-3">
          <TextField v-model="price" :label="card ? 'Worth' : 'Other price'" inputmode="decimal" autocomplete="off" :placeholder="line.list === null ? '' : amount(line.list)" :error="problems.price" />
          <TextField v-if="!card" v-model="discount" label="Discount %" inputmode="decimal" autocomplete="off" placeholder="0" :error="problems.discount" />
        </div>
      </template>
      <div v-if="tracking" class="space-y-2">
        <FormField v-slot="f" :label="tracking === 'SERIAL' ? 'Serial numbers, one on each line' : 'Batch'" :error="problems.lots"><textarea v-if="tracking === 'SERIAL'" :id="f.id" v-model="lots" rows="2" class="input" autocapitalize="characters" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /><input v-else :id="f.id" v-model="lots" class="input min-h-11" autocomplete="off" :placeholder="back ? '' : 'The one that expires first'" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /></FormField>
        <div v-if="choices.length" class="flex max-h-36 flex-wrap gap-2 overflow-y-auto" role="group" :aria-label="back ? 'Sold numbers' : 'In stock here'"><button v-for="c in choices" :key="c.number" type="button" class="min-h-9 rounded-lg border px-3 text-sm" :class="has(c.number) ? 'border-brand bg-brand/10 font-medium' : 'border-edge bg-panel'" :aria-pressed="has(c.number)" @click="toggle(c.number)">{{ c.number }}<span v-if="c.expiresOn" class="text-quiet">, until {{ formatDate(c.expiresOn) }}</span></button></div>
      </div>
      <div v-if="bill.order" class="grid grid-cols-2 gap-3">
        <FormField v-slot="f" label="Course"><select :id="f.id" v-model="course" class="input min-h-11"><option value="">None</option><option v-for="c in 5" :key="c" :value="String(c)">{{ c }}</option></select></FormField>
        <TextField v-model="guest" label="Guest number" inputmode="numeric" autocomplete="off" :error="problems.guest" />
      </div>
      <TextField v-model="note" :label="bill.order ? 'Note for the kitchen and the receipt' : 'Note on the receipt'" autocomplete="off" maxlength="200" />
      <div class="flex justify-between gap-2"><UButton color="error" variant="soft" icon="i-lucide-trash-2" @click="drop">Remove</UButton><UButton type="submit" size="lg">Save</UButton></div>
    </form>
  </ModalDialog>
</template>
