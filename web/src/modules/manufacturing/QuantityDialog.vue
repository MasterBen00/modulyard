<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { post } from '../../core/api'
import { formatNumber } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** More or fewer than planned, while the order is on the floor. */
const props = defineProps<{ url: string; quantity: string; unit: string }>()
const emit = defineEmits<{ close: [] }>()
const client = useQueryClient()
const form = useForm()
const quantity = ref(String(Number(props.quantity)))
async function save() {
  if (!(await form.submit(() => post(`${props.url}/quantity`, { quantity: quantity.value || null })))) return
  toast('Quantity changed')
  // The page draws itself anew with the new data, so this has to be closed by then.
  emit('close')
  await client.invalidateQueries()
}
</script>

<template>
  <ModalDialog title="Change the quantity" @close="emit('close')">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <p>{{ formatNumber(props.quantity) }} {{ unit }} are planned now. The materials, the time and the planned cost change along. What was made and used stays.</p>
      <TextField v-model="quantity" :label="`Make, in ${unit}`" inputmode="decimal" :error="form.fields.value.quantity" />
      <p v-if="form.problem.value && !form.fields.value.quantity" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Change</UButton>
    </form>
  </ModalDialog>
</template>
