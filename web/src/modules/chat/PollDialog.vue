<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { api } from './chat'
import { randomId } from './room'

const props = defineProps<{ channel: string }>()
const emit = defineEmits<{ close: [] }>()
const form = useForm()
const kind = ref('POLL')
const question = ref('')
const options = ref('')
const many = ref(false)
const secret = ref(false)
// One number for this window, so pressing twice asks once.
const clientId = randomId()
async function save() {
  if (await form.submit(() => post(`${api}/channels/${props.channel}/polls`, { clientId, kind: kind.value, question: question.value, options: options.value.split('\n'), many: many.value, secret: secret.value }))) emit('close')
}
</script>

<template>
  <ModalDialog title="Ask or list" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <fieldset class="flex gap-5 text-sm">
        <legend class="mb-1.5 font-medium">What do you need?</legend>
        <label class="flex items-center gap-2"><input v-model="kind" type="radio" value="POLL" />A vote</label>
        <label class="flex items-center gap-2"><input v-model="kind" type="radio" value="LIST" />A list to tick off together</label>
      </fieldset>
      <TextField v-model="question" :label="kind === 'POLL' ? 'Question' : 'Title'" required maxlength="500" :error="form.fields.value.question" />
      <FormField v-slot="x" :label="kind === 'POLL' ? 'Answers' : 'Things to do'" required help="Write each on its own line." :error="form.fields.value.options"><textarea :id="x.id" v-model="options" class="input min-h-28" rows="4" :aria-describedby="x.describedby" /></FormField>
      <div v-if="kind === 'POLL'" class="space-y-2 text-sm">
        <label class="flex items-center gap-2"><input v-model="many" type="checkbox" class="size-4 accent-brand" />People may choose more than one</label>
        <label class="flex items-center gap-2"><input v-model="secret" type="checkbox" class="size-4 accent-brand" />Do not show who chose what</label>
      </div>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Send</UButton>
    </form>
  </ModalDialog>
</template>
