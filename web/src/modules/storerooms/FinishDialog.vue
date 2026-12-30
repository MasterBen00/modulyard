<script setup lang="ts">
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { amount } from './kit'

/** The room is seen together, and what is broken or left behind goes on the last bill. */
const props = defineProps<{ path: string; room: string }>()
const emit = defineEmits<{ close: []; done: [] }>()
const inspection = ref('Empty and clean')
const lines = ref<{ text: string; amount: string }[]>([])
const form = useForm()
const e = computed(() => form.fields.value)
async function save() {
  const deductions = lines.value.filter((l) => l.text.trim() || l.amount.trim()).map((l) => ({ text: l.text.trim(), amount: amount(l.amount) }))
  if (await form.submit(() => post(`${props.path}/finish`, { inspection: inspection.value, deductions }))) emit('done')
}
</script>

<template>
  <ModalDialog :title="`End the rental of ${room}`" @close="emit('close')">
    <form class="space-y-4 text-sm" novalidate aria-label="End the rental" @submit.prevent="save">
      <FormField v-slot="x" label="How the room was left" required :error="e.inspection"><textarea :id="x.id" v-model="inspection" class="input min-h-20" /></FormField>
      <fieldset class="space-y-2"><legend class="pb-1 font-medium">Taken from the deposit</legend><p v-if="!lines.length" class="text-quiet">Nothing.</p>
        <div v-for="(l, i) in lines" :key="i" class="flex gap-2"><input v-model="l.text" class="input min-w-0 flex-1" :aria-label="`What for, line ${i + 1}`" placeholder="What for"><input v-model="l.amount" class="input w-28" inputmode="decimal" :aria-label="`Amount, line ${i + 1}`" placeholder="Amount"><UButton color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Remove line ${i + 1}`" @click="lines.splice(i, 1)" /></div>
        <button type="button" class="link" @click="lines.push({ text: '', amount: '' })">Add a line</button><p v-if="e.deductions" role="alert" class="text-bad">{{ e.deductions }}</p></fieldset>
      <p v-if="form.problem.value && !Object.keys(e).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end gap-2"><UButton color="neutral" variant="ghost" @click="emit('close')">Cancel</UButton><UButton type="submit" :loading="form.busy.value">End the rental</UButton></div>
    </form>
  </ModalDialog>
</template>
