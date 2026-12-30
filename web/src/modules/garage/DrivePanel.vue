<script setup lang="ts">
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatMoment, formatMoney, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import SignaturePad from '../../core/ui/SignaturePad.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import RunningBill from '../accounting/RunningBill.vue'
import AgreementPrint from './AgreementPrint.vue'
import { fuel, numberOf, type Agreement } from './kit'
import { usePrint } from './print'
import { useSide } from './side'

/** Handing a courtesy car over, taking it back, and what it costs. */

const props = defineProps<{ type: RecordType; record: Rec }>()
const path = `/api/garage/drives/${props.record.id}`
const { data: a, refresh } = useSide<Agreement>('garage.drive', props.record.id, path)
const state = computed(() => String(props.record.values.state))
const late = computed(() => state.value === 'OUT' && Date.parse(String(props.record.values.untilAt)) < Date.now())
const showing = ref<'OUT' | 'BACK' | null>(null)
const form = useForm()
const o = ref({ driver: '', licence: '', licenceUntil: '', seen: false, meter: '', fuel: '8', damage: '' })
const signature = ref<string | null>(null)
const b = ref({ meter: '', fuel: '8', damage: '', broken: false })
function begin(what: 'OUT' | 'BACK') {
  form.problem.value = ''
  form.fields.value = {}
  if (what === 'OUT') o.value = { driver: props.record.labels.contactId ?? '', licence: '', licenceUntil: '', seen: false, meter: String(a.value?.meter ?? ''), fuel: String(a.value?.fuel ?? 8), damage: a.value?.damage ?? '' }
  else b.value = { meter: '', fuel: String(props.record.values.fuelOut ?? 8), damage: '', broken: false }
  showing.value = what
}
const count = (s: string) => { const n = numberOf(s); return Number.isNaN(n) ? -1 : n }
async function out() { if (await form.submit(() => post(`${path}/out`, { ...o.value, licenceUntil: o.value.licenceUntil || null, meter: count(o.value.meter), fuel: Number(o.value.fuel), damage: o.value.damage.trim() || null, signature: signature.value }))) { showing.value = null; toast('Have a good trip'); await refresh() } }
async function back() { if (await form.submit(() => post(`${path}/back`, { meter: count(b.value.meter), fuel: Number(b.value.fuel), damage: b.value.damage.trim() || null, broken: b.value.broken }))) { showing.value = null; toast('It is back'); await refresh() } }
const { printing, print } = usePrint<boolean>()
const TANK = Array.from({ length: 9 }, (_, i) => 8 - i)
</script>

<template>
  <section v-if="a" class="panel space-y-3 p-4 text-sm" aria-label="Courtesy car"><h2 class="font-semibold">{{ a.car }}, {{ a.plate }}</h2>
    <p v-if="state === 'BOOKED'">Promised from {{ formatMoment(record.values.fromAt as string) }}.</p><p v-else-if="state === 'OUT'" :class="late && 'font-medium text-bad'">{{ late ? 'It should have been back at' : 'Comes back at' }} {{ formatMoment(record.values.untilAt as string) }}.</p><p v-else-if="state === 'BACK'">Back since {{ formatMoment(record.values.backAt as string) }}, after {{ formatNumber(Number(record.values.meterIn) - Number(record.values.meterOut)) }} {{ a.distanceUnit.toLowerCase() }}.</p>
    <dl class="space-y-1"><div v-if="Number(a.dayPrice)" class="flex justify-between gap-3"><dt class="text-quiet">Each day</dt><dd>{{ formatMoney(a.dayPrice) }}</dd></div><div v-if="Number(a.distancePrice)" class="flex justify-between gap-3"><dt class="text-quiet">Each {{ a.distanceUnit.toLowerCase() }}{{ a.freeDistance ? ` after ${formatNumber(a.freeDistance)} a day` : '' }}</dt><dd>{{ formatMoney(a.distancePrice) }}</dd></div><div v-if="Number(a.fuelPrice)" class="flex justify-between gap-3"><dt class="text-quiet">Each eighth of the tank that is missing</dt><dd>{{ formatMoney(a.fuelPrice) }}</dd></div></dl>
    <div class="flex flex-wrap gap-2"><UButton v-if="a.canDesk && state === 'BOOKED'" size="sm" icon="i-lucide-key-round" @click="begin('OUT')">Hand it over</UButton><UButton v-if="a.canDesk && state === 'OUT'" size="sm" icon="i-lucide-undo-2" @click="begin('BACK')">Take it back</UButton><UButton v-if="['OUT', 'BACK'].includes(state)" size="sm" color="neutral" variant="outline" icon="i-lucide-printer" @click="print(true)">Agreement</UButton></div>
    <ModalDialog v-if="showing === 'OUT'" title="Hand the car over" @close="showing = null"><form class="space-y-4 text-sm" novalidate @submit.prevent="out"><TextField v-model="o.driver" label="Who drives" required maxlength="200" :error="form.fields.value.driver" /><div class="grid grid-cols-2 gap-3"><TextField v-model="o.licence" label="Number of the licence" required maxlength="60" :error="form.fields.value.licence" /><TextField v-model="o.licenceUntil" type="date" label="Good until" :error="form.fields.value.licenceUntil" /></div><div><label class="flex items-center gap-2"><input v-model="o.seen" type="checkbox">I saw the licence, and it is theirs</label><p v-if="form.fields.value.seen" class="mt-1 text-bad">{{ form.fields.value.seen }}</p></div>
      <div class="grid grid-cols-2 gap-3"><TextField v-model="o.meter" :label="`Meter, ${a.distanceUnit.toLowerCase()}`" inputmode="numeric" :error="form.fields.value.meter" /><FormField v-slot="x" label="Fuel" :error="form.fields.value.fuel"><select :id="x.id" v-model="o.fuel" class="input"><option v-for="n in TANK" :key="n" :value="String(n)">{{ fuel(n) }}</option></select></FormField></div><FormField v-slot="x" label="Damage that is there already"><textarea :id="x.id" v-model="o.damage" class="input min-h-16" maxlength="2000" /></FormField>
      <p v-if="a.terms" class="max-h-32 overflow-y-auto rounded-md border border-line p-3 whitespace-pre-line text-quiet">{{ a.terms }}</p><div><SignaturePad v-model="signature" /><p v-if="form.fields.value.signature" class="mt-1 text-bad">{{ form.fields.value.signature }}</p></div><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Hand over</UButton></div></form></ModalDialog>
    <ModalDialog v-if="showing === 'BACK'" title="Take the car back" @close="showing = null"><form class="space-y-4 text-sm" novalidate @submit.prevent="back"><p class="text-quiet">It went with {{ formatNumber(record.values.meterOut as string) }} {{ a.distanceUnit.toLowerCase() }}, tank {{ fuel(record.values.fuelOut as string) }}.</p><div class="grid grid-cols-2 gap-3"><TextField v-model="b.meter" :label="`Meter, ${a.distanceUnit.toLowerCase()}`" inputmode="numeric" :error="form.fields.value.meter" /><FormField v-slot="x" label="Fuel" :error="form.fields.value.fuel"><select :id="x.id" v-model="b.fuel" class="input"><option v-for="n in TANK" :key="n" :value="String(n)">{{ fuel(n) }}</option></select></FormField></div><p v-if="record.values.damageOut" class="rounded-md bg-canvas p-3">Damage it had: {{ record.values.damageOut }}</p><FormField v-slot="x" label="New damage"><textarea :id="x.id" v-model="b.damage" class="input min-h-16" maxlength="2000" /></FormField><label class="flex items-center gap-2"><input v-model="b.broken" type="checkbox">Nobody can drive it until it is repaired</label><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">It is back</UButton></div></form></ModalDialog>
    <AgreementPrint v-if="printing" :record="record" :about="a" /></section>
  <RunningBill v-if="state === 'BACK' && Number(record.values.total)" type="garage.drive" :id="record.id" title="Bill" />
</template>
