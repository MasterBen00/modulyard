<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../core/api'
import { today } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** Pieces and materials leave for the company that does this step. */
const props = defineProps<{ step: { id: string | null; name: string; supplier: string | null; left: string }; unit: string; due: string }>()
const emit = defineEmits<{ close: [] }>()
const client = useQueryClient()
const router = useRouter()
const form = useForm()
const quantity = ref('')
const dueOn = ref(props.due < today() ? today() : props.due)
const note = ref('')
async function save() {
  let id = ''
  if (!(await form.submit(async () => { id = (await post<{ id: string }>(`/api/manufacturing/work/${props.step.id}/send`, { quantity: quantity.value || null, dueOn: dueOn.value || null, note: note.value || null })).id }))) return
  toast('Sent')
  emit('close')
  await client.invalidateQueries()
  await router.push(`/r/manufacturing.outside/${id}`)
}
</script>

<template>
  <ModalDialog :title="`Send to ${step.supplier}`" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <p class="text-sm text-quiet">For {{ step.name.toLowerCase() }}. The materials of this step are taken from stock and go along.</p>
      <div class="grid grid-cols-2 gap-4"><TextField v-model="quantity" :label="`How many, in ${unit}`" inputmode="decimal" placeholder="All that are ready" :error="form.fields.value.quantity" /><TextField v-model="dueOn" label="Back by" type="date" :error="form.fields.value.dueOn" /></div>
      <TextField v-model="note" label="Note for the supplier" maxlength="2000" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Send</UButton>
    </form>
  </ModalDialog>
</template>
