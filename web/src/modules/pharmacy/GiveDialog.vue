<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import { formatMoney } from '../../core/format'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import SignaturePad from '../../core/ui/SignaturePad.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import type { FillView } from './kit'

const props = defineProps<{ fill: FillView }>()
const emit = defineEmits<{ close: []; done: [] }>()
const to = ref(props.fill.patient)
const proof = ref('')
const explained = ref(false)
const later = ref(false)
const signature = ref<string | null>(null)
const form = useForm()
async function save() {
  if (!(await form.submit(() => post(`/api/pharmacy/fills/${props.fill.id}/give`, { to: to.value, proof: proof.value || null, explained: explained.value, later: later.value, signature: signature.value })))) return
  toast('Handed out')
  emit('done')
}
</script>

<template>
  <ModalDialog title="Hand it out" @close="emit('close')">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <TextField v-model="to" label="Who takes it?" required maxlength="200" :error="form.fields.value.to" />
      <TextField v-if="fill.controlled" v-model="proof" label="What did they show?" required maxlength="200" placeholder="Such as a passport" :error="form.fields.value.proof" />
      <div><label class="flex items-start gap-2"><input v-model="explained" type="checkbox" class="mt-0.5"><span>They know how to take it</span></label><p v-if="form.fields.value.explained" class="mt-1 text-bad">{{ form.fields.value.explained }}</p></div>
      <template v-if="Number(fill.toPay)"><p>{{ formatMoney(fill.toPay) }} is still to pay. Take the payment first.</p><label v-if="can('pharmacy.money.change')" class="flex items-center gap-2"><input v-model="later" type="checkbox">They pay another day</label></template>
      <div><p class="mb-1.5"><span class="font-medium">Signature</span> <span class="text-quiet">Not needed.</span></p><SignaturePad v-model="signature" /></div>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Handed out</UButton></div>
    </form>
  </ModalDialog>
</template>
