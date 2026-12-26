<script setup lang="ts">
import { computed, ref } from 'vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { typed } from './money'
import { connected, openDrawer } from './printer'
import { amount, moveCash, start } from './till'

const emit = defineEmits<{ close: [] }>()
const reason = ref(start.value!.reasons[0]?.id ?? '')
const chosen = computed(() => start.value!.reasons.find((r) => r.id === reason.value))
const value = ref('')
const note = ref('')
const form = useForm()
const bad = ref('')
async function save() {
  const a = typed(value.value)
  bad.value = a === null || Number(a) <= 0 ? 'Enter an amount above zero.' : ''
  if (bad.value) return
  if (!(await form.submit(() => moveCash(reason.value, `${chosen.value!.name}: ${amount(a!)}`, a!, note.value.trim())))) return
  if (connected()) openDrawer().catch(() => {})
  toast(chosen.value!.way === 'IN' ? 'Cash added' : 'Cash taken out')
  emit('close')
}
</script>

<template>
  <ModalDialog title="Cash in or out" @close="emit('close')">
    <p v-if="!start!.reasons.length" class="text-sm text-quiet">There are no cash reasons yet. Add them under Till settings.</p>
    <form v-else class="space-y-4" novalidate @submit.prevent="save">
      <FormField v-slot="f" label="Reason"><select :id="f.id" v-model="reason" class="input min-h-11">
        <optgroup label="Into the till"><option v-for="r in start!.reasons.filter((x) => x.way === 'IN')" :key="r.id" :value="r.id">{{ r.name }}</option></optgroup>
        <optgroup label="Out of the till"><option v-for="r in start!.reasons.filter((x) => x.way === 'OUT')" :key="r.id" :value="r.id">{{ r.name }}</option></optgroup>
      </select></FormField>
      <TextField v-model="value" label="Amount" required autofocus inputmode="decimal" autocomplete="off" :error="bad || form.fields.value.amount" />
      <TextField v-model="note" label="Note" autocomplete="off" maxlength="200" />
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" size="lg" :loading="form.busy.value">{{ chosen?.way === 'IN' ? 'Put into the till' : 'Take out of the till' }}</UButton>
    </form>
  </ModalDialog>
</template>
