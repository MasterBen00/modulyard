<script setup lang="ts">
import { reactive, ref } from 'vue'
import { post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import type { Question } from './kit'

/** Questions about health before somebody trains. Every one needs an answer. */
const props = defineProps<{ path: string; questions: Question[]; name: string }>()
const emit = defineEmits<{ saved: [] }>()
const answers = reactive(props.questions.map(() => ({ yes: null as boolean | null, text: '' })))
const signed = ref('')
const text = ref('')
const missing = ref(false)
const form = useForm()
async function send() {
  missing.value = answers.some((a) => a.yes === null)
  if (missing.value) return
  if (await form.submit(() => post(props.path, { answers: answers.map((a) => ({ yes: a.yes, text: a.text || null })), signed: signed.value, text: text.value || null }))) emit('saved')
}
</script>

<template>
  <form class="space-y-4 text-sm" novalidate @submit.prevent="send">
    <fieldset v-for="(q, i) in questions" :key="q.question" class="border-b border-line pb-3">
      <legend class="font-medium">{{ q.question }}</legend>
      <div class="mt-2 flex gap-4"><label class="flex items-center gap-2"><input v-model="answers[i]!.yes" type="radio" :name="`health-${i}`" :value="false">No</label><label class="flex items-center gap-2"><input v-model="answers[i]!.yes" type="radio" :name="`health-${i}`" :value="true">Yes</label></div>
      <input v-if="answers[i]!.yes" v-model="answers[i]!.text" class="input mt-2" maxlength="500" :aria-label="`More about: ${q.question}`" placeholder="Tell us more, if you like">
    </fieldset>
    <FormField v-slot="x" label="Anything else we should know"><textarea :id="x.id" v-model="text" class="input min-h-16" maxlength="2000" /></FormField>
    <TextField v-model="signed" label="Full name, as a signature" required maxlength="200" autocomplete="name" :placeholder="name" help="With the name you say that the answers are true, and that you tell us when something changes." :error="form.fields.value.signed" />
    <p v-if="missing" role="alert" class="text-bad">Please answer every question.</p><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save the answers</UButton>
  </form>
</template>
