<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { useRefresh } from './refresh'

const props = defineProps<{ type: string; id: string }>()
const emit = defineEmits<{ close: [] }>()
interface Filled { to: string | null; subject: string; text: string; stopped: boolean }
const refresh = useRefresh()
const form = useForm()
const about = ref<Filled | null>(null)
const template = ref<string | null>(null)
const subject = ref('')
const text = ref('')
async function fill(templateId: string | null) {
  await form.submit(async () => {
    about.value = await post<Filled>('/api/m/crm/emails/fill', { type: props.type, id: props.id, templateId })
    if (templateId) { subject.value = about.value.subject; text.value = about.value.text }
  })
}
onMounted(() => fill(null))
async function send() {
  if (!(await form.submit(() => post('/api/m/crm/emails', { type: props.type, id: props.id, subject: subject.value, text: text.value })))) return
  toast('The email is on its way')
  emit('close')
  await refresh()
}
</script>

<template>
  <ModalDialog title="Write an email" wide @close="emit('close')">
    <p v-if="about?.stopped" role="alert" class="text-sm">{{ about.to }} asked for no more emails, so nothing can be sent from here.</p>
    <p v-else-if="about && !about.to" role="alert" class="text-sm">There is no email address yet. Add one first.</p>
    <form v-else class="space-y-4" novalidate @submit.prevent="send">
      <p class="text-sm">To <span class="font-medium break-words">{{ about?.to }}</span></p>
      <FormField v-slot="x" label="Start from a template"><LinkInput :id="x.id" v-model="template" link-to="crm.email_template" placeholder="None" @picked="$event && fill($event.id)" /></FormField>
      <TextField v-model="subject" label="Subject" maxlength="200" :error="form.fields.value.subject" />
      <FormField v-slot="x" label="Text" :error="form.fields.value.text" help="Your name, your address for answers, and a link for no more emails are added below."><textarea :id="x.id" v-model="text" class="input min-h-48" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" icon="i-lucide-send" :loading="form.busy.value" :disabled="!about">Send</UButton>
    </form>
  </ModalDialog>
</template>
