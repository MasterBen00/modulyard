<script setup lang="ts">
import { computed, reactive } from 'vue'
import { post } from '../../core/api'
import { currencyDecimals, formatMoney } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { COVERS, amount, firstMonth, type Room } from './kit'

const props = defineProps<{ room: Room; day: string }>()
const emit = defineEmits<{ close: []; done: [id: string] }>()
const f = reactive({ contactId: null as string | null, startsOn: props.day, price: String(Number(props.room.price)), deposit: String(Number(props.room.deposit)), months: '1', discount: '', discountMonths: '', insurance: 'NONE', goodsValue: '', secondName: '', secondEmail: '', signature: '', agreed: false })
const requestKey = crypto.randomUUID()
const form = useForm()
const e = computed(() => form.fields.value)
const first = computed(() => { const p = Number(amount(f.price)); return f.startsOn && Number.isFinite(p) ? firstMonth(p, f.startsOn, currencyDecimals()) : null })
async function save() {
  let id = ''
  if (await form.submit(async () => {
    const made = await post<{ id: string }>('/api/storerooms/contracts', { roomId: props.room.id, contactId: f.contactId, startsOn: f.startsOn || null, price: amount(f.price), deposit: amount(f.deposit), months: Number(f.months), discount: amount(f.discount), discountMonths: amount(f.discountMonths), insurance: f.insurance, goodsValue: amount(f.goodsValue), secondName: f.secondName.trim() || null, secondEmail: f.secondEmail.trim() || null, signature: f.signature, agreed: f.agreed, requestKey })
    id = made.id
  })) emit('done', id)
}
</script>

<template>
  <ModalDialog :title="`Rent room ${room.name}`" wide @close="emit('close')">
    <form class="space-y-4 text-sm" novalidate aria-label="Rent this room" @submit.prevent="save">
      <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <FormField v-slot="x" label="Customer" required :error="e.contactId"><LinkInput :id="x.id" v-model="f.contactId" link-to="contacts.contact" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
        <TextField v-model="f.startsOn" type="date" label="First day" required :error="e.startsOn" />
        <TextField v-model="f.price" label="Price a month" inputmode="decimal" required :error="e.price" /><TextField v-model="f.deposit" label="Deposit" inputmode="decimal" :error="e.deposit" />
        <FormField v-slot="x" label="Pays in advance" :error="e.months"><select :id="x.id" v-model="f.months" class="input"><option value="1">Every month</option><option value="3">Every 3 months</option><option value="12">Every year</option></select></FormField>
        <FormField v-slot="x" label="Cover" :error="e.insurance"><select :id="x.id" v-model="f.insurance" class="input"><option v-for="(t, k) in COVERS" :key="k" :value="k">{{ t }}</option></select></FormField>
        <TextField v-if="f.insurance !== 'NONE'" v-model="f.goodsValue" label="What the goods are worth" inputmode="decimal" :error="e.goodsValue" />
      </div>
      <details class="rounded-md border border-line p-3"><summary class="cursor-pointer font-medium">Discount and a second person</summary><div class="mt-3 grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="f.discount" label="Discount in percent" inputmode="decimal" :error="e.discount" /><TextField v-model="f.discountMonths" label="For the first months" inputmode="numeric" :error="e.discountMonths" /><TextField v-model="f.secondName" label="Second person" :error="e.secondName" /><TextField v-model="f.secondEmail" type="email" label="Their email" :error="e.secondEmail" /></div></details>
      <div class="space-y-3 border-t border-line pt-4"><TextField v-model="f.signature" label="Signed by" required help="The name of the person who read the terms of the house." :error="e.signature" /><label class="flex items-start gap-2"><input v-model="f.agreed" type="checkbox" class="mt-0.5"><span>They read the terms and agree</span></label><p v-if="e.agreed" role="alert" class="text-bad">{{ e.agreed }}</p></div>
      <p v-if="e.roomId || e.requestKey || (form.problem.value && !Object.keys(e).length)" role="alert" class="text-bad">{{ e.roomId ?? e.requestKey ?? form.problem.value }}</p>
      <div class="flex flex-wrap items-center justify-between gap-3"><p v-if="first !== null" class="text-quiet">The first month costs {{ formatMoney(first) }}, by days.</p><div class="ml-auto flex gap-2"><UButton color="neutral" variant="ghost" @click="emit('close')">Cancel</UButton><UButton type="submit" :loading="form.busy.value">Rent the room</UButton></div></div>
    </form>
  </ModalDialog>
</template>
