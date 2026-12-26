<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { useRefresh } from './refresh'

/** Asks why a deal was won or lost, or why a lead is closed. */
const props = defineProps<{ title: string; path: string; won: boolean; done: string }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const reasonId = ref<string | null>(null)
const note = ref('')
async function send() {
  if (!(await form.submit(() => post(props.path, { won: props.won, reasonId: reasonId.value, note: note.value })))) return
  toast(props.done)
  emit('close')
  await refresh()
}
</script>

<template>
  <ModalDialog :title @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="send">
      <FormField v-slot="x" label="Why?" :required="!won" :error="form.fields.value.reasonId"><LinkInput :id="x.id" v-model="reasonId" link-to="crm.reason" :where="`kind=${won ? 'WON' : 'LOST'}`" placeholder="Choose a reason" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
      <FormField v-slot="x" label="More about it"><textarea :id="x.id" v-model="note" class="input min-h-20" maxlength="5000" /></FormField>
      <p v-if="form.problem.value && !form.fields.value.reasonId" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">{{ title }}</UButton>
    </form>
  </ModalDialog>
</template>
